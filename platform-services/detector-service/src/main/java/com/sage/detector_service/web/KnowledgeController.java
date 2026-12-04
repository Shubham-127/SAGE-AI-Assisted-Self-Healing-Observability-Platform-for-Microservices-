package com.sage.detector_service.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Lists the past cases stored in pgvector, so the dashboard can show them.
@RestController
@RequestMapping("/api/ai")
@CrossOrigin(origins = "*")
public class KnowledgeController {

    private final JdbcTemplate jdbc;

    public KnowledgeController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/knowledge")
    public List<Map<String, Object>> list() {
        // Learned cases first, then the seed cases.
        return jdbc.query("""
                SELECT metadata->>'title' AS title,
                       metadata->>'rootCause' AS root_cause,
                       metadata->>'action' AS action,
                       metadata->>'source' AS source
                FROM vector_store
                ORDER BY CASE WHEN metadata->>'source' = 'seed' THEN 1 ELSE 0 END, metadata->>'title'
                """, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", rs.getString("title"));
            m.put("rootCause", rs.getString("root_cause"));
            m.put("action", rs.getString("action"));
            m.put("source", rs.getString("source"));
            return m;
        });
    }
}