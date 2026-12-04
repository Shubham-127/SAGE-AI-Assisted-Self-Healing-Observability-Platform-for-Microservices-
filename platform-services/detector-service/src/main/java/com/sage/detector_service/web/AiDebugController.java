package com.sage.detector_service.web;

import com.sage.detector_service.service.KnowledgeBase;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// A quick test: is the LLM alive, and does the vector search return results?
@RestController
@RequestMapping("/api/ai")
@CrossOrigin(origins = "*")
public class AiDebugController {

    private final ChatClient chat;
    private final KnowledgeBase kb;

    public AiDebugController(ChatClient.Builder builder, KnowledgeBase kb) {
        this.chat = builder.build();
        this.kb = kb;
    }

    @GetMapping("/ping")
    public Map<String, Object> ping() {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            out.put("chat", chat.prompt().user("Reply with the single word OK").call().content());
        } catch (Exception e) {
            out.put("chatError", e.toString());
        }
        try {
            out.put("knowledgeBaseMatches", kb.search("inventory service database connections exhausted, slow then errors"));
        } catch (Exception e) {
            out.put("searchError", e.toString());
        }
        return out;
    }
}