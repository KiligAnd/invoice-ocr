package com.example.invoice.service;

import com.example.invoice.config.ArkConfig;
import com.example.invoice.model.dto.ArkEmbeddingRequest;
import com.example.invoice.model.dto.ArkEmbeddingResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 文本向量化服务 复用现有 arkRestClient 调火山方舟 /embeddings/multimodal
 * 仅 rag.duplicate-check.enabled=true 时装配 关闭时此Bean不存在 主链路零影响
 *
 * 设计要点：
 * 1. 本地缓存相同文本的向量 查重场景同一凭证可能多次触发 命中缓存省调用费用
 * 2. 失败返回空数组(长度0) 不抛异常 由调用方降级（跳过查重）保证不阻塞主流程
 * 3. 该接口一次请求只返回一个融合向量（非批量）故批量场景逐条调用
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "rag.duplicate-check", name = "enabled", havingValue = "true")
public class EmbeddingService {

    private final RestClient arkRestClient;
    private final ArkConfig arkConfig;
    // key=指纹文本 value=向量 相同文本复用避免重复付费
    private final Map<String, float[]> cache = new ConcurrentHashMap<>();

    public EmbeddingService(RestClient arkRestClient, ArkConfig arkConfig) {
        this.arkRestClient = arkRestClient;
        this.arkConfig = arkConfig;
    }

    /** 单条文本向量化 失败返回空数组 调用方需校验长度 */
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            return new float[0];
        }
        float[] cached = cache.get(text);
        if (cached != null) {
            return cached;
        }
        try {
            float[] vector = embedSingle(text);
            if (vector.length > 0) {
                cache.put(text, vector);
            }
            return vector;
        } catch (Exception e) {
            log.warn("[RAG] 向量化失败 text={} err={}", head(text), e.getMessage());
            return new float[0];
        }
    }

    /**
     * 批量向量化 严格按入参顺序返回（与texts一一对应 空文本对应空数组）
     * 该接口不支持一次返回多个向量 故逐条调用 结果与顺序天然对齐
     */
    public List<float[]> embedBatch(List<String> texts) {
        List<float[]> result = new ArrayList<>();
        if (texts == null) {
            return result;
        }
        for (String text : texts) {
            result.add(embed(text));
        }
        return result;
    }

    /** 真正调用接口 每次请求只含一个text元素 返回单个向量 失败返回空数组 */
    private float[] embedSingle(String text) {
        ArkEmbeddingRequest request = new ArkEmbeddingRequest();
        request.setModel(arkConfig.getEmbeddingModel());
        request.setInput(List.of(new ArkEmbeddingRequest.InputItem("text", text)));

        ArkEmbeddingResponse response = arkRestClient.post()
                .uri("/embeddings/multimodal")
                .body(request)
                .retrieve()
                .body(ArkEmbeddingResponse.class);

        if (response == null || response.getData() == null || response.getData().getEmbedding() == null) {
            log.warn("[RAG] 向量化响应为空 text={}", head(text));
            return new float[0];
        }
        return response.getData().getEmbedding();
    }

    private String head(String s) {
        return s.length() <= 30 ? s : s.substring(0, 30) + "...";
    }
}
