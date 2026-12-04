package com.sage.detector_service.model;

// The JSON shape we ask the LLM to produce. Spring turns the reply into this record.
public record Diagnosis(String rootCause, String action, String reasoning) {}