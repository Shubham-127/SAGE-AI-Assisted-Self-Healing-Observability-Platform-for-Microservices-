package com.sage.detector_service.service;

import com.sage.detector_service.model.Incident;
import com.sage.detector_service.model.ServiceStats;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class DetectorService {

    private static final Map<String, List<String>> DEPENDS_ON = new LinkedHashMap<>();
    private static final Map<String, Integer> PORTS = Map.of(
            "order-service", 8081, "inventory-service", 8080, "payment-service", 8082);
    static {
        DEPENDS_ON.put("order-service", List.of("inventory-service", "payment-service"));
        DEPENDS_ON.put("inventory-service", List.of());
        DEPENDS_ON.put("payment-service", List.of());
    }

    private static final long CONFIRM_MS = 10_000;

    private final Map<String, ServiceStats> stats = new ConcurrentHashMap<>();
    private final Map<String, Long> rootSince = new ConcurrentHashMap<>();
    private final List<Incident> incidents = new CopyOnWriteArrayList<>();
    private int counter = 0;

    // NEW: the AI runs on its OWN thread, so a slow model never blocks detection.
    private final AiAnalyzer ai;
    private final ExecutorService aiPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sage-ai");
        t.setDaemon(true);
        return t;
    });

    public DetectorService(AiAnalyzer ai) {
        this.ai = ai;
    }

    private record Snap(int n, double avgMs, double errorPct, boolean anomalous) {}

    public void record(String service, long responseTimeMs, boolean error) {
        stats.computeIfAbsent(service, k -> new ServiceStats()).add(responseTimeMs, error);
    }

    private Snap snap(String service) {
        ServiceStats st = stats.get(service);
        List<ServiceStats.Event> r = (st == null) ? List.of() : st.recent();
        if (r.isEmpty()) return new Snap(0, 0, 0, false);
        double avg = r.stream().mapToLong(ServiceStats.Event::responseTimeMs).average().orElse(0);
        double err = 100.0 * r.stream().filter(ServiceStats.Event::error).count() / r.size();
        return new Snap(r.size(), avg, err, avg >= 1000 || err >= 50);
    }

    @Scheduled(fixedDelay = 1000)
    public synchronized void analyze() {
        Set<String> anomalous = new HashSet<>();
        for (String s : DEPENDS_ON.keySet()) {
            if (snap(s).anomalous()) anomalous.add(s);
        }

        Set<String> roots = new HashSet<>();
        for (String s : anomalous) {
            boolean dependencyBroken = DEPENDS_ON.get(s).stream().anyMatch(anomalous::contains);
            if (!dependencyBroken) roots.add(s);
        }

        long now = System.currentTimeMillis();
        rootSince.keySet().removeIf(s -> !roots.contains(s));

        for (String root : roots) {
            rootSince.putIfAbsent(root, now);
            boolean alreadyOpen = incidents.stream()
                    .anyMatch(i -> i.rootService.equals(root) && i.status.equals("OPEN"));
            if (!alreadyOpen && now - rootSince.get(root) >= CONFIRM_MS) {
                openIncident(root, anomalous);
            }
        }

        for (Incident i : incidents) {
            if (i.status.equals("OPEN") && !roots.contains(i.rootService)) {
                i.status = "RESOLVED";
                i.resolvedAt = Instant.now().toString();
                aiPool.submit(() -> ai.learn(i));   // NEW: the learning loop
            }
        }
    }

    private void openIncident(String root, Set<String> anomalous) {
        Snap sn = snap(root);
        List<String> affected = new ArrayList<>();
        for (String s : anomalous) {
            if (!s.equals(root) && DEPENDS_ON.get(s).contains(root)) affected.add(s);
        }
        List<String> evidence = new ArrayList<>();
        evidence.add(String.format("%s: average %.0f ms and %.0f%% errors over its last %d requests",
                root, sn.avgMs(), sn.errorPct(), sn.n()));
        for (String a : affected) {
            evidence.add(a + " is also anomalous, but it calls " + root + ": a symptom, not the cause");
        }

        Incident inc = new Incident();
        inc.id = "INC-" + String.format("%03d", ++counter);
        inc.rootService = root;
        inc.affected = affected;
        inc.evidence = evidence;
        inc.suggestedAction = sn.errorPct() >= 50 ? "RESTART_POD" : "SCALE_UP";
        inc.status = "OPEN";
        inc.openedAt = Instant.now().toString();
        inc.aiStatus = "PENDING";
        inc.suggestedAction = sn.errorPct() >= 50 ? "RESTART_POD" : "SCALE_UP";
        String latencyClass = sn.avgMs() >= 6000 ? "very slow (over 6 seconds)"
                : sn.avgMs() >= 1000 ? "slow (1 to 6 seconds)" : "normal speed";
        String errorClass = sn.errorPct() >= 90 ? "almost every request fails"
                : sn.errorPct() >= 50 ? "most requests fail"
                : sn.errorPct() > 0 ? "some requests fail" : "no errors";
        inc.signature = "SERVICE: " + root + " | latency: " + latencyClass + " | errors: " + errorClass
                + " | AFFECTED: " + (affected.isEmpty() ? "none" : String.join(", ", affected));
        incidents.add(0, inc);

        aiPool.submit(() -> ai.analyze(inc));       // NEW: ask the AI, without waiting
    }

    public List<Map<String, Object>> services() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String s : DEPENDS_ON.keySet()) {
            Snap sn = snap(s);
            boolean dependencyBroken = sn.anomalous()
                    && DEPENDS_ON.get(s).stream().anyMatch(d -> snap(d).anomalous());
            String health = sn.n() == 0 ? "idle"
                    : !sn.anomalous() ? "healthy"
                    : sn.errorPct() >= 50 ? "down" : "degraded";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s);
            m.put("port", PORTS.get(s));
            m.put("health", health);
            m.put("avgMs", Math.round(sn.avgMs()));
            m.put("errorPct", Math.round(sn.errorPct()));
            m.put("role", !sn.anomalous() ? "ok" : dependencyBroken ? "symptom" : "root");
            m.put("dependsOn", DEPENDS_ON.get(s));
            m.put("history", stats.containsKey(s) ? stats.get(s).history() : List.of());
            out.add(m);
        }
        return out;
    }

    public List<Incident> incidents() {
        return incidents;
    }
}