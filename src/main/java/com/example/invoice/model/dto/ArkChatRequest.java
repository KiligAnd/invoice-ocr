package com.example.invoice.model.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
public class ArkChatRequest {
    // 接入点ID/模型名
    private String model;
    // 消息列表
    private List<Message> messages;
    // 温度设0 发票识别为确定性任务 禁止随机输出
    private Double temperature = 0.0;
    // 最大输出token数 防止多页PDF长输出被截断
    @JsonProperty("max_tokens")
    private Integer maxTokens;
    // 深度思考开关 发票识别为抽取类任务 无需推理链
    private Thinking thinking;
    // 强制JSON输出 json_object 接入点模型不支持时由配置关闭
    @JsonProperty("response_format")
    private ResponseFormat responseFormat;

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Message {
        // system/user
        private String role;
        // 内容 系统提示词为字符串，用户消息为内容数组
        private Object content;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ContentItem {
        // text/image_url
        private String type;
        // type=text时使用
        private String text;
        // type=image_url时使用
        private ImageUrl image_url;
    }

    @Data
    @AllArgsConstructor
    public static class ImageUrl {
        // 带MIME头的base64图片地址
        private String url;
    }

    @Data
    @AllArgsConstructor
    public static class Thinking {
        // enabled/disabled
        private String type;
    }

    @Data
    @AllArgsConstructor
    public static class ResponseFormat {
        // json_object
        private String type;
    }
}
