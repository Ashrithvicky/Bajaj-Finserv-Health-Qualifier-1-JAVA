package com.example.webhook_sql_app.service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.apache.commons.io.FileUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import com.example.webhook_sql_app.dto.FinalQueryRequest;
import com.example.webhook_sql_app.dto.GenerateWebhookRequest;
import com.example.webhook_sql_app.dto.GenerateWebhookResponse;
import com.example.webhook_sql_app.util.FileUtil;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WebhookService {

    private final RestTemplate restTemplate;

    private static final String GENERATE_URL =
            "https://bfhldevapigw.healthrx.co.in/hiring/generateWebhook/JAVA";

    // Updated Question 1 file id from:
    // https://drive.google.com/file/d/1LAPx2to9zmN5NDY0tkMrJRnVXf_1guNr/view
    private static final String QUESTION1_FILE_ID = "1LAPx2to9zmN5NDY0tkMrJRnVXf_1guNr";

    // Keep this unless your Question 2 link changed
    private static final String QUESTION2_FILE_ID = "https://drive.google.com/file/d/1b0p5C-6fUrUQglJVaWWAAB3P12IfoBCH/view";

    private static final String DATA_DIR = "data/questions/";
    private static final String RESULT_DIR = "data/results/";

    public void executeTask() {
        try {
            // Ensure base folders exist
            FileUtil.ensureDir(DATA_DIR);
            FileUtil.ensureDir(RESULT_DIR);

            // 1) Call generateWebhook with YOUR real details
            GenerateWebhookRequest gwReq = new GenerateWebhookRequest();
            gwReq.setName("VIGNESHWAR");
            gwReq.setRegNo("21MIC0177");
            gwReq.setEmail("vigneshwar.si2021@vitstudent.ac.in");

            GenerateWebhookResponse gwResp =
                    restTemplate.postForObject(GENERATE_URL, gwReq, GenerateWebhookResponse.class);

            if (gwResp == null) {
                logAndSaveError("generateWebhook returned null");
                return;
            }

            String webhook = gwResp.getWebhook();
            String accessToken = gwResp.getAccessToken();
            String regNo = (gwResp.getRegNo() != null) ? gwResp.getRegNo() : gwReq.getRegNo();

            if (webhook == null || accessToken == null) {
                logAndSaveError("Missing webhook or accessToken in response");
                return;
            }

            // 2) Decide which question based on last two digits of regNo
            int lastTwo = extractLastTwoDigits(regNo);
            boolean isOdd = (lastTwo % 2 != 0);

            // 3) Download the correct question PDF from Google Drive
            String selectedFileId = isOdd ? QUESTION1_FILE_ID : QUESTION2_FILE_ID;
            String fileName = "question-" + regNo + (isOdd ? "-Q1.pdf" : "-Q2.pdf");
            String localPdfPath = DATA_DIR + fileName;

            try {
                String downloadUrl = buildDriveDownloadUrl(selectedFileId);
                downloadFile(downloadUrl, localPdfPath);

                // 4) Parse the PDF text and store alongside
                String parsedText = parsePdfToText(localPdfPath);
                FileUtil.writeStringToFile(parsedText, localPdfPath.replace(".pdf", ".txt"));
            } catch (Exception pdfEx) {
                // Don't stop the whole task if PDF fails – just log it
                pdfEx.printStackTrace();
                logAndSaveError("Question download/parse failed: " + pdfEx.getMessage());
            }

            // 5) Build final SQL for the given question
            String finalSql = isOdd ? getQuestion1Sql() : getQuestion2Sql();

            // 6) Save result JSON locally
            Map<String, Object> result = new HashMap<>();
            result.put("regNo", regNo);
            result.put("question", isOdd ? "Question 1" : "Question 2");
            result.put("finalQuery", finalSql);
            result.put("timestamp", Instant.now().toString());

            FileUtil.writeStringToFile(
                    mapToJsonSimple(result),
                    RESULT_DIR + "result-" + regNo + ".json"
            );

            // 7) Submit finalQuery to the webhook with JWT token
            submitFinalQuery(webhook, accessToken, finalSql);

            System.out.println("Task completed successfully for regNo: " + regNo);

        } catch (Exception ex) {
            // Print full stack trace to console
            ex.printStackTrace();

            // Save full stack trace to error.log
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                ex.printStackTrace(new java.io.PrintWriter(sw));
                String fullStackTrace = sw.toString();
                logAndSaveError(fullStackTrace);
            } catch (Exception ignored) {
            }
        }
    }

    // ====== SQL for Question 1 and 2 ======

    private String getQuestion1Sql() {
        return """
            SELECT 
                d.department_name AS DEPARTMENT_NAME,
                p.amount AS SALARY,
                CONCAT(e.first_name, ' ', e.last_name) AS EMPLOYEE_NAME,
                TIMESTAMPDIFF(YEAR, e.dob, CURDATE()) AS AGE
            FROM department d
            JOIN employee e ON d.department_id = e.department
            JOIN payments p ON e.emp_id = p.emp_id
            WHERE DAY(p.payment_time) != 1
              AND p.amount = (
                  SELECT MAX(p2.amount)
                  FROM payments p2
                  JOIN employee e2 ON p2.emp_id = e2.emp_id
                  WHERE e2.department = d.department_id
                    AND DAY(p2.payment_time) != 1
              )
            ORDER BY d.department_id;
            """;
    }

    private String getQuestion2Sql() {
        return """
            SELECT 
                d.department_name AS DEPARTMENT_NAME,
                AVG(TIMESTAMPDIFF(YEAR, e.dob, CURDATE())) AS AVERAGE_AGE,
                GROUP_CONCAT(
                    CONCAT(e.first_name, ' ', e.last_name)
                    ORDER BY e.emp_id ASC
                    SEPARATOR ', '
                ) AS EMPLOYEE_LIST
            FROM department d
            JOIN employee e ON d.department_id = e.department
            JOIN payments p ON e.emp_id = p.emp_id
            WHERE p.amount > 70000
            GROUP BY d.department_id, d.department_name
            ORDER BY d.department_id DESC;
            """;
    }

    // ====== Helpers ======

    private int extractLastTwoDigits(String regNo) {
        String digits = regNo.replaceAll("[^0-9]", "");
        if (digits.length() < 2) return 0;
        return Integer.parseInt(digits.substring(digits.length() - 2));
    }

    private String buildDriveDownloadUrl(String fileId) {
        return "https://drive.google.com/uc?export=download&id=" + fileId;
    }

    private void downloadFile(String urlStr, String localPath) throws IOException {
        FileUtil.ensureDir(new File(localPath).getParent());
        URL url = new URL(urlStr);
        File output = new File(localPath);
        try (InputStream in = url.openStream()) {
            FileUtils.copyInputStreamToFile(in, output);
        }
    }

    private String parsePdfToText(String localPdfPath) {
        try (PDDocument doc = PDDocument.load(new File(localPdfPath))) {
            return new PDFTextStripper().getText(doc);
        } catch (Exception ex) {
            return "ERROR parsing PDF: " + ex.getMessage();
        }
    }

    private void submitFinalQuery(String webhook, String token, String finalQuery) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        // ✅ EXACTLY as problem statement: Authorization: <accessToken>
        headers.set("Authorization", token);

        HttpEntity<FinalQueryRequest> entity =
                new HttpEntity<>(new FinalQueryRequest(finalQuery), headers);

        String response = restTemplate.postForObject(webhook, entity, String.class);
        System.out.println("Webhook response: " + response);
    }

    private String mapToJsonSimple(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{\n");
        map.forEach((k, v) ->
                sb.append("  \"")
                  .append(k)
                  .append("\": \"")
                  .append(String.valueOf(v).replace("\"", "\\\""))
                  .append("\",\n")
        );
        if (sb.lastIndexOf(",") == sb.length() - 2) {
            sb.setLength(sb.length() - 2); // remove last comma
        }
        sb.append("\n}");
        return sb.toString();
    }

    private void logAndSaveError(String err) {
        try {
            FileUtil.ensureDir(RESULT_DIR);
            FileUtil.writeStringToFile("ERROR:\n" + err, RESULT_DIR + "error.log");
        } catch (Exception ignore) {
        }
    }
}
