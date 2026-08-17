package org.example.it213_session03_bai5.service;

import org.example.it213_session03_bai5.dto.CandidateExtraction;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class SelfHealingExtractionService {

    private final ChatModel chatModel;

    public SelfHealingExtractionService(ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    public CandidateExtraction extractWithRetry(
            String rawText,
            int maxRetries
    ) {

        if (rawText == null || rawText.isBlank()) {
            return fallback();
        }

        if (maxRetries < 0) {
            maxRetries = 0;
        }

        BeanOutputConverter<CandidateExtraction> converter =
                new BeanOutputConverter<>(CandidateExtraction.class);

        String formatInstructions = converter.getFormat();

        String errorFeedback = "";

        for (int attempt = 0; attempt <= maxRetries; attempt++) {

            try {

                String prompt = buildPrompt(
                        rawText,
                        formatInstructions,
                        errorFeedback
                );

                String response = chatModel.call(
                                new Prompt(prompt)
                        )
                        .getResult()
                        .getOutput()
                        .getText();

                CandidateExtraction result =
                        converter.convert(response);

                if (result != null) {
                    return result;
                }

                errorFeedback =
                        "The previous response was converted to null. "
                                + "Return a valid JSON object matching the required schema.";

            } catch (Exception exception) {

                String errorMessage = exception.getMessage();

                if (errorMessage == null || errorMessage.isBlank()) {
                    errorMessage = exception.getClass().getSimpleName();
                }

                errorFeedback = """
                        YOUR PREVIOUS RESPONSE FAILED TO PARSE.

                        PARSER ERROR:
                        %s

                        CORRECTION REQUIRED:
                        - Fix the JSON according to the parser error.
                        - Return a complete and valid JSON object.
                        - Follow the required schema exactly.
                        - Do not return Markdown.
                        - Do not return ```json.
                        - Do not add explanations.
                        - Return JSON only.
                        """.formatted(errorMessage);

                System.err.println(
                        "[Self-Healing] Attempt "
                                + (attempt + 1)
                                + " failed: "
                                + errorMessage
                );
            }
        }

        System.err.println(
                "[Self-Healing] All attempts failed. "
                        + "Returning fallback result."
        );

        return fallback();
    }

    private String buildPrompt(
            String rawText,
            String formatInstructions,
            String errorFeedback
    ) {

        return """
                You are an HR resume extraction assistant.

                TASK:
                Extract candidate information from the resume text
                and return it as a structured JSON object.

                STRICT RULES:
                - Return ONLY valid JSON.
                - Do NOT return Markdown.
                - Do NOT use ```json.
                - Do NOT add explanations.
                - Do NOT add comments.
                - Do NOT add text before or after the JSON.
                - Follow the provided JSON schema exactly.
                - yearsExperience must be a non-negative integer.
                - skills must be a JSON array of strings.

                OUTPUT FORMAT:
                %s

                RESUME TEXT:
                %s

                %s
                """.formatted(
                formatInstructions,
                rawText,
                errorFeedback
        );
    }

    private CandidateExtraction fallback() {

        return new CandidateExtraction(
                "",
                "",
                "",
                List.of(),
                0
        );
    }
}
