package org.example.it213_session03_bai5.dto;

import java.util.List;

public record CandidateExtraction(
        String fullName,
        String phone,
        String email,
        List<String> skills,
        int yearsExperience
) {
}