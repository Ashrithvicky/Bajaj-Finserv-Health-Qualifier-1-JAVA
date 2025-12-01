package com.example.webhook_sql_app.runner;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.example.webhook_sql_app.service.WebhookService;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class StartupRunner implements ApplicationRunner {

    private final WebhookService webhookService;

    @Override
    public void run(ApplicationArguments args) {
        webhookService.executeTask();
    }
}
