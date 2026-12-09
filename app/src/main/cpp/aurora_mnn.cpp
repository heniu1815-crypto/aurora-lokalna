// Aurora MNN 384x384 LCM pipeline.
#include <jni.h>
#include <atomic>
#include <fstream>
#include <iostream>
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>
#include <cmath>
#include <cstring>
#include <stdexcept>
#include <memory>
#include <random>
#include <string>
#include <vector>
#include <algorithm>
#include <cstdint>

using F=std::vector<float>;
using namespace MNN;
static void check(bool b,const char* why){if(!b)throw std::runtime_error(why);}
struct Graph {
 std::unique_ptr<Interpreter> net;
 Session* s=nullptr;
 std::vector<std::pair<std::string,Tensor*>> inputs;
 explicit Graph(const std::string& path,int threads):net(Interpreter::createFromFile(path.c_str())){
  check(bool(net),"Nie mozna wczytac modelu MNN");
  ScheduleConfig cfg; cfg.type=MNN_FORWARD_CPU; cfg.numThread=threads;
  BackendConfig backend; backend.memory=BackendConfig::Memory_Low; cfg.backendConfig=&backend;
  s=net->createSession(cfg); check(s!=nullptr,"Nie mozna uruchomic grafu MNN");
  for(auto& it:net->getSessionInputAll(s)) inputs.emplace_back(it);
 }
 ~Graph(){if(s)net->releaseSession(s);}
 template<class T> void feed(Tensor* t,const T* x,size_t n){
  Tensor h(t,Tensor::CAFFE); check((size_t)h.elementSize()==n && h.getType().bytes()==sizeof(T),"Nieprawidlowy rozmiar danych MNN");
  memcpy(h.host<T>(),x,n*sizeof(T)); check(t->copyFromHostTensor(&h),"Nie mozna zapisac tensora MNN");
 }
 void run(){check(net->runSession(s)==NO_ERROR,"Blad obliczen MNN");}
 F read(size_t n) {
  for(auto& it:net->getSessionOutputAll(s)){
   auto t=it.second; if((size_t)t->elementSize()!=n)continue;
   Tensor h(t,Tensor::CAFFE); check(h.getType().code==halide_type_float && h.getType().bits==32,"Nieprawidlowy typ wyniku MNN");
   check(t->copyToHostTensor(&h),"Nie mozna odczytac wyniku MNN");
   return F(h.host<float>(),h.host<float>()+n);
  }
  throw std::runtime_error("Brak wyniku grafu MNN");
 }
};
struct Engine {
 static constexpr int sz=384, lat=48, pixels=sz*sz, n=4*lat*lat;
 Graph text, unet, dec;
 F alpha;
 std::atomic<bool> cancel{false};
 std::atomic<int> phase{0};
 Engine(const std::string& p,int threads):text(p+"/text_encoder.mnn",threads),unet(p+"/unet.mnn",threads),dec(p+"/taesd_decoder.mnn",threads),alpha(1000){
  float prod=1.0f;for(int i=0;i<1000;i++){float b=std::sqrt(.00085f)+(std::sqrt(.012f)-std::sqrt(.00085f))*i/999.0f;prod*=1-b*b;alpha[i]=prod;}
  std::vector<int> shapes={1,4,lat,lat};
  auto reshape=[&](Graph& g,bool isDecoder){
   bool resized=false; for(auto& [key,t]:g.inputs){ auto dims=t->shape(); if(dims.size()!=4)continue; if(dims[1]==4){if(dims!=shapes){g.net->resizeTensor(t,shapes);resized=true;}}
    else if(!isDecoder && key.rfind("adapter",0)==0 && key.size()==8 && key[7]>='0' && key[7]<='3'){const int scales[]={1,2,4,8};int d=lat/scales[key[7]-'0'];dims[2]=dims[3]=d;if(t->shape()!=dims){g.net->resizeTensor(t,dims);resized=true;}}}
   if(resized)g.net->resizeSession(g.s);
  };reshape(unet,false);reshape(dec,true);
 }
 std::vector<jint> generate(const std::vector<jint>& ids,int steps,uint32_t seed){
  check(ids.size()==77 && (steps==4||steps==6),"Bledne ustawienia generowania");
  for(auto& [key,t]:text.inputs){
   const int count=t->elementSize();check(count==77,"Nieznane wejscie modelu CLIP");
   auto v=ids;if(key.find("position")!=std::string::npos)for(int j=0;j<77;j++)v[j]=j;
   else if(key.find("mask")!=std::string::npos)std::fill(v.begin(),v.end(),1);
   if(t->getType().bits==64){std::vector<int64_t> l(v.begin(),v.end());text.feed(t,l.data(),l.size());}
   else text.feed(t,v.data(),v.size());
  }
  text.run();F cond=text.read(77*768);
  std::mt19937 rng(seed);std::normal_distribution<float> normal;F latent(n);
  for(auto& x:latent)x=normal(rng);
  auto stop=[&](){check(!cancel.load(),"Anulowano");};
  for(int step=0;step<steps;step++){
   stop();int time=999-20*(step*50/steps);phase.store(step+1);
   for(auto& [key,t]:unet.inputs){
    const int count=t->elementSize();
    if(count==n)unet.feed(t,latent.data(),latent.size());
    else if(count==77*768)unet.feed(t,cond.data(),cond.size());
    else if(count==1){auto dtype=t->getType();if(dtype.code==halide_type_float){float ts=time;unet.feed(t,&ts,1);}else if(dtype.bits==64){int64_t ts=time;unet.feed(t,&ts,1);}else{int32_t ts=time;unet.feed(t,&ts,1);}}
    else if(key.rfind("adapter",0)==0){F zero(count,0);unet.feed(t,zero.data(),zero.size());}
    else throw std::runtime_error("Nieznane wejscie UNet");
   }
   unet.run();F eps=unet.read(n);float a=alpha[time],scaled=time*10.0f;float out=scaled/std::sqrt(scaled*scaled+.25f),skip=.25f/(scaled*scaled+.25f);
   float next=step+1<steps ? alpha[999-20*((step+1)*50/steps)]:1.0f;
   const float signal=std::sqrt(a),noise=std::sqrt(1-a),nextSig=std::sqrt(next),nextNoise=std::sqrt(1-next);
   for(int j=0;j<n;j++){float x0=(latent[j]-noise*eps[j])/signal;float denoised=out*x0+skip*latent[j];latent[j]=denoised*nextSig+(nextNoise>0?nextNoise*normal(rng):0.0f);}
  }
  stop();check(dec.inputs.size()==1,"Nieznane wejscie TAESD");dec.feed(dec.inputs.front().second,latent.data(),latent.size());dec.run();F rgb=dec.read(3*pixels);
  std::vector<jint> result(pixels);
  for(int i=0;i<pixels;i++){int c[3];for(int j=0;j<3;j++){float x=rgb[i+j*pixels];check(std::isfinite(x),"Model zwrocil bledne piksele");c[j]=int(std::clamp(x,0.0f,1.0f)*255+0.5f);}result[i]=(jint)(0xff000000u|(c[0]<<16)|(c[1]<<8)|c[2]);}
  return result;
 }
};
static void fail(JNIEnv* e,const char* msg){e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),msg);}
extern "C" JNIEXPORT jlong JNICALL Java_dev_nanochat_FastImageNative_open(JNIEnv* e,jobject,jstring path,jint threads){
 const char* u=e->GetStringUTFChars(path,nullptr);if(!u)return 0;std::string p(u);e->ReleaseStringUTFChars(path,u);
 try{return reinterpret_cast<jlong>(new Engine(p,std::clamp((int)threads,1,8)));}catch(const std::exception& ex){fail(e,ex.what());return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_dev_nanochat_FastImageNative_close(JNIEnv*,jobject,jlong ptr){delete reinterpret_cast<Engine*>(ptr);}
extern "C" JNIEXPORT jintArray JNICALL Java_dev_nanochat_FastImageNative_draw(JNIEnv* e,jobject,jlong ptr,jintArray ids,jint steps,jint seed){
 try{check(ptr && e->GetArrayLength(ids)==77,"Nieprawidlowe wejscie");std::vector<jint> tokens(77);e->GetIntArrayRegion(ids,0,77,tokens.data());auto image=reinterpret_cast<Engine*>(ptr)->generate(tokens,steps,seed);jintArray out=e->NewIntArray(image.size());if(out)e->SetIntArrayRegion(out,0,image.size(),image.data());return out;}catch(const std::exception& ex){fail(e,ex.what());return nullptr;}
}

extern "C" JNIEXPORT void JNICALL Java_dev_nanochat_FastImageNative_cancel(JNIEnv*,jobject,jlong ptr){if(ptr)reinterpret_cast<Engine*>(ptr)->cancel.store(true);}
extern "C" JNIEXPORT void JNICALL Java_dev_nanochat_FastImageNative_reset(JNIEnv*,jobject,jlong ptr){if(ptr){reinterpret_cast<Engine*>(ptr)->cancel.store(false);reinterpret_cast<Engine*>(ptr)->phase.store(0);}}
extern "C" JNIEXPORT jint JNICALL Java_dev_nanochat_FastImageNative_phase(JNIEnv*,jobject,jlong ptr){return ptr?reinterpret_cast<Engine*>(ptr)->phase.load():0;}
#ifdef AURORA_HOST_TEST
int main(int argc,char** argv){
 try{
  Engine e(argv[1],4);
  for(auto g:{&e.text,&e.unet,&e.dec}){
   for(auto& [key,t]:g->inputs){std::cout << key << ":";for(int d:t->shape())std::cout<<" "<<d;std::cout<<" dtype="<<(int)t->getType().code<<"/"<<(int)t->getType().bits<<"\n";}
  }
  std::cout.flush();
  std::vector<jint> ids(77,49407);
  ids[0]=49406; for(int i=4;i<argc && i<80;i++) ids[i-4]=std::stoi(argv[i]);
  int reps=argc>3?std::stoi(argv[3]):1;
  for(int n=0;n<reps;n++){auto p=e.generate(ids,4,42);std::ofstream f(argv[2],std::ios::binary);f<<"P6\n384 384\n255\n";for(uint32_t q:p){f.put(q>>16);f.put(q>>8);f.put(q);}}
 }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
}
#endif

