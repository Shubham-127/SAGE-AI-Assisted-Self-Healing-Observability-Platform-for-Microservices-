//package com.sage.detector_service.model;
//
//import java.util.List;
//
//// One case file. Public fields are turned into JSON automatically for the dashboard.
//public class Incident {
//    public String id;                 // INC-001 ...
//    public String rootService;        // the service that is REALLY broken
//    public List<String> affected;     // services that only LOOK broken because of it
//    public List<String> evidence;     // the reasoning lines
//    public String suggestedAction;    // RESTART_POD or SCALE_UP
//    public String status;             // OPEN or RESOLVED
//    public String openedAt;
//    public String resolvedAt;
//}
package com.sage.detector_service.model;

import java.util.List;

// One case file. Public fields are turned into JSON automatically for the dashboard.
public class Incident {
    public String id;
    public String rootService;
    public List<String> affected;
    public List<String> evidence;
    public String suggestedAction;     // the simple rule-based action (the fallback)
    public String status;              // OPEN or RESOLVED
    public String openedAt;
    public String resolvedAt;

    // ---- filled in later by the AI layer (a different thread) ----
    public volatile String aiStatus = "NOT_STARTED";   // PENDING, DONE or FALLBACK
    public volatile String aiRootCause;
    public volatile String aiReasoning;
    public volatile String aiAction;
    public volatile int aiConfidencePct;
    public volatile String decision;                    // AUTO_EXECUTE or ESCALATE_TO_HUMAN
    public volatile String decisionReason;
    public volatile double topSimilarity;
    public volatile List<String> precedents = List.of();
    public volatile String model;
    public String signature;                  // short qualitative description used for the pgvector search
    public volatile boolean agreesWithRule;   // true when the AI action equals the rule-based action
}