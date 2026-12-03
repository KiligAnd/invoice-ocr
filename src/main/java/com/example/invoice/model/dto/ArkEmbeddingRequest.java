package com.example.invoice.model.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 火山方舟向量化请求（/embeddings/multimodal）
 * input 为数组 元素 type=text 时传 text 纯文本查重只需text类型
 */
@Data
@NoArgsConstructor
public class ArkEmbeddingRequest {

    private String model;
    private List<InputItem> input;

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class InputItem {
        /** 输入类型 text=文本 image_url=图片 */
        private String type;
        private String text;
    }
}
