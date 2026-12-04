package com.sage.detector_service.service;

import com.sage.detector_service.model.Diagnosis;
import com.sage.detector_service.model.Incident;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AiAnalyzer {

    // The safety rules live HERE, in plain Java. The LLM can never change them.
    private static final List<String> WHITELIST = List.of("RESTART_POD", "SCALE_UP");
    private static final double CONFIDENCE_GATE = 0.85;

    private static final String SYSTEM = """
            You are SAGE, an assistant for site reliability engineers.
            You receive measured evidence about a broken microservice and similar past incidents.
            Decide the single most likely root cause and ONE action.
            Allowed actions: RESTART_POD (service is failing or stuck) or SCALE_UP (service is only slow under load).
            Reply with JSON only: rootCause, action, reasoning (reasoning: two short sentences).
            """;

    private final ChatClient chat;
    private final KnowledgeBase kb;
    private final String modelName;

    public AiAnalyzer(ChatClient.Builder builder, KnowledgeBase kb,
                      @Value("${spring.ai.ollama.chat.options.model}") String modelName) {
        this.chat = builder.build();
        this.kb = kb;
        this.modelName = modelName;
    }

    // Called on a background thread. Fills the AI fields of the incident.
    public void analyze(Incident inc) {
        inc.model = modelName;
        try {
            // 1. RETRIEVAL: the evidence becomes the search query.
            String query = inc.signature;
            List<KnowledgeBase.Match> matches = kb.search(query);
            KnowledgeBase.Match top = matches.isEmpty() ? null : matches.get(0);
            double sim = top == null ? 0.0 : top.score();
            inc.topSimilarity = sim;
            inc.precedents = matches.stream()
                    .map(m -> String.format("%s (similarity %.2f, fix %s)", m.title(), m.score(), m.action()))
                    .toList();

            // 2. GENERATION: give the model the evidence and the past cases.
            StringBuilder user = new StringBuilder("MEASURED EVIDENCE:\n");
            for (String e : inc.evidence) user.append("- ").append(e).append("\n");
            user.append("\nSIMILAR PAST INCIDENTS:\n");
            if (matches.isEmpty()) user.append("(none)\n");
            for (KnowledgeBase.Match m : matches) {
                user.append(String.format("- %s | cause: %s | fix: %s | similarity %.2f%n",
                        m.title(), m.rootCause(), m.action(), m.score()));
            }
            Diagnosis d = chat.prompt().system(SYSTEM).user(user.toString()).call().entity(Diagnosis.class);

            // 3. VALIDATE: never trust the model's action blindly.
            String action = d.action() == null ? "" : d.action().trim().toUpperCase();
            boolean validAction = WHITELIST.contains(action);
            if (!validAction) action = inc.suggestedAction;
            inc.agreesWithRule = validAction && action.equals(inc.suggestedAction);// fall back to the simple rule

            // 4. CONFIDENCE, computed by us: high only if the model agrees with the closest past fix.
            double confidence = (top != null && action.equals(top.action())) ? sim : Math.min(sim, 0.60);

            inc.aiRootCause = d.rootCause();
            inc.aiReasoning = d.reasoning();
            inc.aiAction = action;
            inc.aiConfidencePct = (int) Math.round(confidence * 100);

            // 5. THE SAFETY GATE.
            // 5. THE SAFETY GATE.
            if (!validAction) {
                inc.decision = "ESCALATE_TO_HUMAN";
                inc.decisionReason = "The model proposed an action outside the whitelist, so the rule-based action is shown";
            } else if (!inc.agreesWithRule) {
                inc.decision = "ESCALATE_TO_HUMAN";
                inc.decisionReason = "The AI proposed " + action + " but the detector's rule says " + inc.suggestedAction
                        + ", so a human must decide";
            } else if (confidence >= CONFIDENCE_GATE) {
                inc.decision = "AUTO_EXECUTE";
                inc.decisionReason = action + " is whitelisted, agrees with the detector's rule, and confidence "
                        + inc.aiConfidencePct + "% is at least 85%";
            } else {
                inc.decision = "ESCALATE_TO_HUMAN";
                inc.decisionReason = "Confidence " + inc.aiConfidencePct + "% is below 85%";
            }
            inc.aiStatus = "DONE";
            System.out.println("SAGE AI " + inc.id + ": " + action + " " + inc.aiConfidencePct + "% -> " + inc.decision);
        } catch (Exception e) {
            // The AI being down must never break incident handling.
            inc.aiRootCause = "AI unavailable: " + e.getClass().getSimpleName();
            inc.aiReasoning = String.valueOf(e.getMessage());
            inc.aiAction = inc.suggestedAction;
            inc.aiConfidencePct = 0;
            inc.decision = "ESCALATE_TO_HUMAN";
            inc.decisionReason = "AI layer failed, using the rule-based action";
            inc.aiStatus = "FALLBACK";
            System.out.println("SAGE AI failed for " + inc.id + ": " + e);
        }
    }

    // THE LEARNING LOOP: a resolved incident becomes a new case, unless we already knew it.
    public void learn(Incident inc) {
        try {
            // Learn only when the AI agreed with the independent rule, and the pattern is genuinely new.
            if (!"DONE".equals(inc.aiStatus) || !inc.agreesWithRule || inc.topSimilarity >= 0.92) return;
            String text = inc.signature;
            kb.add("Learned: incident on " + inc.rootService, text, inc.aiRootCause, inc.aiAction, "learned from " + inc.id);
            System.out.println("SAGE learned from " + inc.id);
        } catch (Exception e) {
            System.out.println("SAGE could not learn from " + inc.id + ": " + e);
        }
    }
}