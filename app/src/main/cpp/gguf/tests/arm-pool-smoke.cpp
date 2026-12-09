#include "../aurora_gguf.cpp"
#include <cstdio>

int main(int argc, char **argv) {
    if (argc != 2 && argc != 3) return 1;
    int opt_buffer_logs = 0;
    llama_log_set([] (ggml_log_level, const char *line, void *count) {
        if (std::strstr(line,"CPU_KLEIDIAI") != nullptr) ++*static_cast<int *>(count);
    }, &opt_buffer_logs);
    llama_backend_init();
    const auto run = [&](bool persistent, int prefill_threads, bool opt_in = false) {
        Model engine;
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        mp.load_mode = LLAMA_LOAD_MODE_MMAP;
        mp.use_extra_bufts = opt_in && has_opt_in_kernels();
        mp.load_mtp = false;
        engine.model = llama_model_load_from_file(argv[1],mp);
        if (!engine.model) throw std::runtime_error("Unable to load fixture");
        auto cp = llama_context_default_params();
        cp.n_ctx = 512; cp.n_batch = cp.n_ubatch = 128;
        cp.n_threads = 2; cp.n_threads_batch = prefill_threads;
        cp.n_seq_max = 1; cp.offload_kqv = false;
        cp.abort_callback = abort_decode; cp.abort_callback_data = &engine;
        engine.context = llama_init_from_model(engine.model,cp);
        if (!engine.context) throw std::runtime_error("Unable to build context");
        if (persistent) engine.attach_pools(2,prefill_threads);
        std::string prompt;
        for (size_t i = 0; i < 56; i++) prompt += "Once upon a time. ";
        auto tokens = prompt_tokens(engine,{{"system","Short story"},{"user",prompt+"Żółw spotkał 🌙."}});
        if (tokens.size() <= 128) throw std::runtime_error("Expected several prefill batches");
        std::vector<llama_token> output;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (auto memory = llama_get_memory(engine.context)) llama_memory_clear(memory,true);
            for (size_t i = 0; i < tokens.size(); i += 128) {
                if (llama_decode(engine.context,llama_batch_get_one(tokens.data()+i,std::min<size_t>(128,tokens.size()-i))) != 0)
                    throw std::runtime_error("Prefill failed");
            }
            auto sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>(llama_sampler_init_greedy(),&llama_sampler_free);
            const auto *vocab = llama_model_get_vocab(engine.model);
            std::vector<llama_token> candidate;
            for (int i = 0; i < 24; i++) {
                auto token = llama_sampler_sample(sampler.get(),engine.context,-1);
                if (llama_vocab_is_eog(vocab,token)) break;
                candidate.push_back(token);
                if (i + 1 < 24 && llama_decode(engine.context,llama_batch_get_one(&token,1)))
                    throw std::runtime_error("Decode failed");
            }
            if (candidate.empty() || (attempt > 0 && candidate != output))
                throw std::runtime_error("Rerun differs");
            output = std::move(candidate);
        }
        // Verify retained callback and safe context-before-pools destruction.
        engine.stop.store(true);
        if (!engine.cancelled() || !abort_decode(&engine)) throw std::runtime_error("Abort callback failed");
        return output;
    };
    try {
        auto baseline = run(false,4);
        if (baseline != run(true,4) || baseline != run(true,2)) throw std::runtime_error("ARM64 greedy output differs");
        std::printf("ARM64 emulator: identical %zu greedy tokens for disposable, split persistent and shared persistent pools.\n",baseline.size());
        if (argc == 3) {
            const bool eligible = has_opt_in_kernels();
            if (eligible != (std::strcmp(argv[2],"available") == 0))
                throw std::runtime_error("Kernel capability gate differs from emulator expectation");
            if (opt_buffer_logs != 0) throw std::runtime_error("Default run selected an opt-in buffer");
            auto optimized = run(true,4,true);
            if (!eligible && (optimized != baseline || opt_buffer_logs != 0))
                throw std::runtime_error("Unsupported-CPU opt-in did not fall back");
            if (eligible && opt_buffer_logs == 0)
                throw std::runtime_error("Fixture did not actually select a KleidiAI buffer");
            std::printf("Kernel trial: eligible=%d, KleidiAI buffer log hits=%d, exact greedy parity=%d.\n",
                eligible,opt_buffer_logs,optimized == baseline);
        }
    } catch (const std::exception &e) {
        std::fprintf(stderr,"%s\n",e.what()); return 2;
    }
    llama_backend_free();
}
