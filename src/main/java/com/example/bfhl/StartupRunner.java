package com.example.bfhl;

import com.example.bfhl.dto.FinalQueryRequest;
import com.example.bfhl.dto.GenerateWebhookRequest;
import com.example.bfhl.dto.GenerateWebhookResponse;
import com.example.bfhl.exception.WebhookException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class StartupRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupRunner.class);

    private final RestTemplate restTemplate;

    @Value("${bfhl.name}")
    private String name;

    @Value("${bfhl.reg-no}")
    private String regNo;

    @Value("${bfhl.email}")
    private String email;

    @Value("${bfhl.generate-webhook-url}")
    private String generateWebhookUrl;

    private static final String FINAL_QUERY = """
            WITH high_earners AS (
                SELECT DISTINCT
                    e.EMP_ID,
                    e.FIRST_NAME,
                    e.LAST_NAME,
                    e.DOB,
                    e.DEPARTMENT
                FROM EMPLOYEE e
                JOIN PAYMENTS p
                    ON p.EMP_ID = e.EMP_ID
                WHERE p.AMOUNT > 70000
            ),
            ranked_employees AS (
                SELECT
                    h.*,
                    ROW_NUMBER() OVER (
                        PARTITION BY h.DEPARTMENT
                        ORDER BY h.FIRST_NAME, h.LAST_NAME
                    ) AS rn
                FROM high_earners h
            )
            SELECT
                d.DEPARTMENT_NAME,
                AVG(TIMESTAMPDIFF(YEAR, r.DOB, CURDATE())) AS AVERAGE_AGE,
                GROUP_CONCAT(
                    CONCAT(r.FIRST_NAME, ' ', r.LAST_NAME)
                    ORDER BY r.FIRST_NAME, r.LAST_NAME
                    SEPARATOR ', '
                ) AS EMPLOYEE_LIST
            FROM ranked_employees r
            JOIN DEPARTMENT d
                ON d.DEPARTMENT_ID = r.DEPARTMENT
            WHERE r.rn <= 10
            GROUP BY
                d.DEPARTMENT_ID,
                d.DEPARTMENT_NAME
            ORDER BY
                d.DEPARTMENT_ID DESC;
            """;

    public StartupRunner(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    @Override
    public void run(String... args) {
        log.info("===== BFHL Qualifier 1 - Java App Started =====");

        try {
            GenerateWebhookResponse webhookResponse = callGenerateWebhook();

            String webhookUrl = webhookResponse.getWebhook();
            String accessToken = webhookResponse.getAccessToken();

            if (webhookUrl == null || webhookUrl.isBlank()) {
                throw new WebhookException("Webhook URL is null or empty in response");
            }
            if (accessToken == null || accessToken.isBlank()) {
                throw new WebhookException("Access token is null or empty in response");
            }

            log.info("Received webhook URL: {}", webhookUrl);
            log.info("Received accessToken (JWT) of length: {}", accessToken.length());
            log.info("Prepared final SQL query to submit.");

            submitFinalQuery(webhookUrl, accessToken, FINAL_QUERY);

            log.info("===== BFHL Qualifier 1 flow completed successfully. =====");
        } catch (Exception e) {
            log.error("Error while executing BFHL qualifier flow", e);
        }
    }

    private GenerateWebhookResponse callGenerateWebhook() {
        log.info("Calling generateWebhook endpoint: {}", generateWebhookUrl);

        GenerateWebhookRequest requestBody =
                new GenerateWebhookRequest(name, regNo, email);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        HttpEntity<GenerateWebhookRequest> entity =
                new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<GenerateWebhookResponse> response = restTemplate.exchange(
                    generateWebhookUrl,
                    HttpMethod.POST,
                    entity,
                    GenerateWebhookResponse.class
            );

            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new WebhookException("Failed to generate webhook. HTTP status: "
                        + response.getStatusCode());
            }

            GenerateWebhookResponse body = response.getBody();
            if (body == null) {
                throw new WebhookException("generateWebhook response body is null");
            }

            return body;

        } catch (RestClientException ex) {
            throw new WebhookException("Error calling generateWebhook API", ex);
        }
    }

    private void submitFinalQuery(String webhookUrl, String accessToken, String finalQuery) {
        log.info("Submitting finalQuery to webhook: {}", webhookUrl);

        FinalQueryRequest finalQueryRequest = new FinalQueryRequest(finalQuery);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        // IMPORTANT: send raw token (no Bearer)
        headers.set("Authorization", accessToken);

        HttpEntity<FinalQueryRequest> entity =
                new HttpEntity<>(finalQueryRequest, headers);

        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    webhookUrl,
                    HttpMethod.POST,
                    entity,
                    String.class
            );

            log.info("Submission HTTP status: {}", response.getStatusCode());
            log.info("Submission response body: {}", response.getBody());

        } catch (RestClientException ex) {
            throw new WebhookException("Error submitting finalQuery to webhook", ex);
        }
    }
}
