package com.bugplatform.core;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Central, thread-safe Token Usage Tracker & Aggregator.
 * Records exact promptTokens, completionTokens, and totalTokens per jobId
 * as well as cumulative dashboard totals (hydrated from H2 on startup).
 */
@Service
public class TokenUsageService {

    public record TokenSnapshot(long promptTokens, long completionTokens, long totalTokens) {}

    private static class MutableCounter {
        final AtomicLong prompt = new AtomicLong(0);
        final AtomicLong completion = new AtomicLong(0);
        final AtomicLong total = new AtomicLong(0);

        void add(long p, long c, long t) {
            prompt.addAndGet(Math.max(0, p));
            completion.addAndGet(Math.max(0, c));
            long effectiveTotal = t > 0 ? t : (Math.max(0, p) + Math.max(0, c));
            total.addAndGet(effectiveTotal);
        }

        TokenSnapshot snapshot() {
            return new TokenSnapshot(prompt.get(), completion.get(), total.get());
        }
    }

    private final AnalysisJobRepository jobRepository;
    private final Map<String, MutableCounter> jobCounters = new ConcurrentHashMap<>();
    private final MutableCounter cumulative = new MutableCounter();

    public TokenUsageService(AnalysisJobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    @PostConstruct
    public void hydrateFromDatabase() {
        long p = 0, c = 0, t = 0;
        for (AnalysisJobRecord rec : jobRepository.findAll()) {
            p += rec.getPromptTokens();
            c += rec.getCompletionTokens();
            t += rec.getTotalTokens();
        }
        cumulative.prompt.set(p);
        cumulative.completion.set(c);
        cumulative.total.set(t);
    }

    /**
     * Records exact tokens for an LLM call or deterministic static/NLP pass.
     */
    public TokenSnapshot record(String jobId, long promptTokens, long completionTokens, long totalTokens) {
        long safeP = Math.max(0, promptTokens);
        long safeC = Math.max(0, completionTokens);
        long safeT = totalTokens > 0 ? totalTokens : (safeP + safeC);

        cumulative.add(safeP, safeC, safeT);
        if (jobId != null && !jobId.isBlank()) {
            MutableCounter jc = jobCounters.computeIfAbsent(jobId, k -> new MutableCounter());
            jc.add(safeP, safeC, safeT);
            return jc.snapshot();
        }
        return cumulative.snapshot();
    }

    /**
     * Deterministic fallback token estimator: ceil(inputLen / 4.0) + ceil(outputLen / 4.0).
     */
    public TokenSnapshot recordEstimate(String jobId, String inputText, String outputText) {
        long prompt = estimateTokens(inputText);
        long completion = estimateTokens(outputText);
        return record(jobId, prompt, completion, prompt + completion);
    }

    public static long estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return (long) Math.ceil(text.length() / 4.0);
    }

    public TokenSnapshot getJobUsage(String jobId) {
        if (jobId == null || jobId.isBlank()) return new TokenSnapshot(0, 0, 0);
        MutableCounter jc = jobCounters.get(jobId);
        if (jc != null) return jc.snapshot();
        return jobRepository.findById(jobId)
                .map(r -> new TokenSnapshot(r.getPromptTokens(), r.getCompletionTokens(), r.getTotalTokens()))
                .orElse(new TokenSnapshot(0, 0, 0));
    }

    public TokenSnapshot getCumulativeUsage() {
        return cumulative.snapshot();
    }

    /**
     * Resets both in-memory counters and per-job cache back to 0.
     */
    public void resetAll() {
        jobCounters.clear();
        cumulative.prompt.set(0);
        cumulative.completion.set(0);
        cumulative.total.set(0);
    }
}
