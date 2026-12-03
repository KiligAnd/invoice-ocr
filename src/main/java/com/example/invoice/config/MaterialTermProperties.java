package com.example.invoice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 五金行业术语映射表 yml配置 invoice.material-terms
 * 代码级后处理兜底 模型输出的纯英文物料名/乱码名命中patterns时归一化为standard标准中文名
 */
@Data
@Component
@ConfigurationProperties(prefix = "invoice")
public class MaterialTermProperties {

    /** 物料术语映射 条目顺序即匹配优先级 */
    private List<MaterialTerm> materialTerms = new ArrayList<>();

    @Data
    public static class MaterialTerm {
        /** 标准物料中文名 */
        private String standard;
        /** 匹配模式列表 词边界匹配 不区分大小写 */
        private List<String> patterns = new ArrayList<>();
    }
}
