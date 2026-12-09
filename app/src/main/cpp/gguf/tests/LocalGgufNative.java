package dev.nanochat;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Real JNI against the pinned llama.cpp fixture, not a model mock. */
public final class LocalGgufNative {
    interface Listener { void onToken(String text); }
    native long open(String path,int context,int threads);
    native long openWithOptions(String path,int context,int decodeThreads,int prefillThreads,boolean persistent);
    native boolean hasOptInKernels();
    native long openWithKernelOptions(String path,int context,int decodeThreads,int prefillThreads,boolean persistent,boolean experimental);
    native void close(long h);
    native int count(long h,String[] roles,String[] contents);
    native int limit(long h);
    native void cancel(long h);
    native long[] stats(long h);
    native String generate(long h,String[] roles,String[] contents,int tokens,float temp,int topK,int seed,Listener listener);
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }

    private record Run(String text, int callbacks, long[] metrics) {}
    private Run run(long handle,String[] roles,String[] messages,int budget) {
        String[] streamed={""}; int[] callbacks={0};
        String text=generate(handle,roles,messages,budget,0f,40,42, s->{
            check(s.startsWith(streamed[0]),"stream is not cumulative");
            check(stats(handle).length == 4,"stats must not deadlock inside the native callback");
            streamed[0]=s; callbacks[0]++;
        });
        check(!text.isBlank() && text.startsWith(streamed[0]) && callbacks[0]>2,"no real token stream");
        long[] m=stats(handle);
        check(m[0]==count(handle,roles,messages) && m[1]>0 && m[2]>0 && m[2]<budget && m[3]>0,
            "invalid counters " + Arrays.toString(m));
        return new Run(text,callbacks[0],m);
    }

    private static double rate(long count, long ns) { return count * 1_000_000_000.0 / ns; }
    private static void printRun(String tag,Run r) {
        long[] m = r.metrics();
        System.out.printf("%s pp=%d %.2f t/s · decode=%d %.2f t/s%n",
            tag,m[0],rate(m[0],m[1]),m[2],rate(m[2],m[3]));
    }

    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        var e = new LocalGgufNative();
        try { e.open(args[1]+".fake", 256, 2); throw new AssertionError("invalid accepted"); }
        catch (IllegalStateException expected) {}
        try { e.openWithOptions(args[1], 256, 1, 0, true); throw new AssertionError("invalid prefill accepted"); }
        catch (IllegalArgumentException expected) {}
        // 300-ish prompt tokens force more than one 128-token prefill batch.
        String[] roles={"system","user"}, msg={"Short story", "Once upon a time. ".repeat(56)+"Żółw spotkał 🌙."};
        long pooled=e.openWithOptions(args[1],512,2,4,true);
        long control=e.openWithOptions(args[1],512,2,4,false);
        long legacy=e.open(args[1],512,2);
        check(pooled>0 && control>0 && legacy>0 && e.count(pooled,roles,msg)>128, "multi-batch fixture did not load");
        check(Arrays.equals(e.stats(pooled),new long[4]),"new context has stale stats");
        Run baseline=e.run(control,roles,msg,48);
        Run accelerated=e.run(pooled,roles,msg,48);
        check(baseline.text().equals(accelerated.text()),"persistent vs disposable greedy output differs");
        check(accelerated.text().equals(e.run(legacy,roles,msg,48).text()),"split pools vs same pool output differs");
        check(!e.hasOptInKernels(),"Linux baseline must not claim optional ARM kernels");
        long fallback=e.openWithKernelOptions(args[1],512,2,4,true,true);
        try { check(accelerated.text().equals(e.run(fallback,roles,msg,48).text()),"unsupported opt-in did not fall back"); }
        finally { e.close(fallback); }
        check(e.limit(pooled)<=512,"context limit differs");
        // Compare repeats in alternating order after warmups; no performance assertion on the host.
        for(int i=0;i<5;i++){
            boolean swap=(i&1)!=0;
            Run first=e.run(swap?control:pooled,roles,msg,48);
            Run second=e.run(swap?pooled:control,roles,msg,48);
            printRun("persistent #"+(i+1),swap?second:first);
            printRun("disposable #"+(i+1),swap?first:second);
            check(first.text().equals(second.text()),"alternating A/B output differs");
        }
        int[] stopped={0};
        String partial=e.generate(pooled,roles,msg,48,0f,40,42,s->{stopped[0]++; e.cancel(pooled);});
        check(stopped[0]==1 && partial.length()>0 && partial.length()<accelerated.text().length(),"not cancelled");
        check(e.stats(pooled)[2]==0,"single-token decode ran after callback cancellation");
        check(accelerated.text().equals(e.run(pooled,roles,msg,48).text()),"rerun differs after cancellation");

        // Explicit closure in flight: shared native context/pool lifetime survives until worker exits.
        var callbackStarted = new CountDownLatch(1);
        var releaseCallback = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        int[] closingCallbacks={0};
        try {
            var future = executor.submit(() -> e.generate(pooled,roles,msg,48,0f,40,42,s->{
                closingCallbacks[0]++;
                callbackStarted.countDown();
                try { check(releaseCallback.await(10,TimeUnit.SECONDS),"timed out waiting for close"); }
                catch (InterruptedException x) { throw new RuntimeException(x); }
            }));
            check(callbackStarted.await(10,TimeUnit.SECONDS),"native callback never entered");
            e.close(pooled);
            e.close(pooled);
            try { e.count(pooled,roles,msg); throw new AssertionError("closed handle accepted"); }
            catch (IllegalArgumentException expected) {}
            releaseCallback.countDown();
            check(!future.get(10,TimeUnit.SECONDS).isBlank() && closingCallbacks[0]==1,"close did not stop in-flight call");
        } finally {
            releaseCallback.countDown(); executor.shutdownNow();
            e.close(pooled); e.close(control); e.close(legacy);
        }
        System.out.println("GGUF JNI smoke passed: A/B greedy parity, independent pools, metrics, cancellation, close-in-flight.");
    }
}
