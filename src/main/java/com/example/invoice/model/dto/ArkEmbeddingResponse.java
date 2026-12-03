package com.example.invoice.model.dto;

import lombok.Data;

/**
 * 火山方舟 /embeddings/multimodal 响应
 * 该接口一次请求只返回一个融合向量 故 data 为单个对象而非数组
 * （input 数组的多个元素会被当作同一个多模态输入的组成部分融合成一个向量）
 */
@Data
public class ArkEmbeddingResponse {

    private EmbeddingData data;

    @Data
    public static class EmbeddingData {
        private float[] embedding;
        private String object;
    }
}
