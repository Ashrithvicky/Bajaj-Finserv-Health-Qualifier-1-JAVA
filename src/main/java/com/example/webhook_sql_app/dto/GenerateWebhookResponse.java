package com.example.webhook_sql_app.dto;

import lombok.Data;

@Data
public class GenerateWebhookResponse {
    private String webhook;
    private String accessToken;
    private String regNo;
}
