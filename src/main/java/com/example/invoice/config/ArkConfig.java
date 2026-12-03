package com.example.invoice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Data
@Configuration
@ConfigurationProperties(prefix = "ark")
public class ArkConfig {
    private String baseUrl;
    private String apiKey;
    private String endpointId;
    private Integer pdfDpi;
    private Integer pdfMaxPages;
    private Integer maxTokens;
    // 材料费专用最大输出token数 明细行多
    private Integer maxTokensMaterial;
    // 强制JSON输出开关 接入点模型不支持时关闭
    private Boolean jsonMode;
    private Integer connectTimeout;
    private Integer readTimeout;
    // 图像长边像素上限 0=不处理 启用(建议2000)前需先过回归评估 仅影响传输体积
    private Integer imageMaxDimension = 0;
    // 向量化模型（凭证查重指纹向量化用） 与chat同账号同api-key 仅指定模型
    private String embeddingModel;
    // 向量化输出维度 实测2048 向量表数组长度对齐用
    private Integer embeddingDim = 2048;

    @Bean
    public RestClient arkRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // Duration重载 避免Spring 6.1中int重载的过时告警
        factory.setConnectTimeout(Duration.ofMillis(connectTimeout));
        factory.setReadTimeout(Duration.ofMillis(readTimeout));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
    }
}
