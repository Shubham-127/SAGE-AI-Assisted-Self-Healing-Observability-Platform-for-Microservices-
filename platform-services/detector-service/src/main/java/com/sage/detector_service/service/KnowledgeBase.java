package com.sage.detector_service.service;

import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

// The memory of SAGE: past incidents stored as embeddings in pgvector.
@Service
public class KnowledgeBase {

    // One search result: which past case, what fixed it, and how similar it is (0 to 1).
    public record Match(String title, String rootCause, String action, double score) {}

    private final VectorStore vectorStore;   // Spring AI creates this for us (pgvector)

    public KnowledgeBase(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    // Runs once after the app has started: put 4 starter cases in, only if the table is empty.
    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        try {
            boolean empty = vectorStore.similaritySearch(
                    SearchRequest.builder().query("incident").topK(1).build()).isEmpty();
            if (!empty) return;

            add("DB connection pool exhausted on inventory-service",
                    "SERVICE: inventory-service | latency: very slow (over 6 seconds) | errors: almost every request fails | AFFECTED: order-service",
                    "Database connection pool exhausted: requests wait several seconds and then fail", "RESTART_POD", "seed");
            add("CPU saturation on inventory-service",
                    "SERVICE: inventory-service | latency: slow (1 to 6 seconds) | errors: no errors | AFFECTED: order-service",
                    "Not enough replicas for the current traffic", "SCALE_UP", "seed");
            add("Slow payment gateway on payment-service",
                    "SERVICE: payment-service | latency: slow (1 to 6 seconds) | errors: no errors | AFFECTED: order-service",
                    "Threads blocked waiting for the external payment gateway", "SCALE_UP", "seed");
            add("Server errors after deploy on payment-service",
                    "SERVICE: payment-service | latency: normal speed | errors: almost every request fails | AFFECTED: order-service",
                    "A bug shipped in the latest release", "RESTART_POD", "seed");
            System.out.println("SAGE knowledge base seeded with 4 cases");
        } catch (Exception e) {
            System.out.println("SAGE could not seed the knowledge base (is Ollama running?): " + e);
        }
    }

    // Search: "which past incidents look like this one?" Returns the top 3.
    public List<Match> search(String query) {
        List<Document> docs = vectorStore.similaritySearch(
                SearchRequest.builder().query(query).topK(3).build());
        return docs.stream().map(d -> {
            Double score = d.getScore();
            return new Match(
                    String.valueOf(d.getMetadata().get("title")),
                    String.valueOf(d.getMetadata().get("rootCause")),
                    String.valueOf(d.getMetadata().get("action")),
                    score == null ? 0.0 : score);
        }).toList();
    }

    // Save a case. "text" is what gets embedded; metadata rides along for display.
    public void add(String title, String text, String rootCause, String action, String source) {
        vectorStore.add(List.of(new Document(text, Map.of(
                "title", String.valueOf(title),
                "rootCause", String.valueOf(rootCause),
                "action", String.valueOf(action),
                "source", String.valueOf(source)))));
    }
}