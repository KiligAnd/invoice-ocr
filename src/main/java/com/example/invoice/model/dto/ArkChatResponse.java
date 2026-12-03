package com.example.invoice.model.dto;

import lombok.Data;

import java.util.List;

@Data
public class ArkChatResponse {
    private List<Choice> choices;

    @Data
    public static class Choice {
        private Message message;
    }

    @Data
    public static class Message {
        private String content;
    }
}
