package com.example.invoice.service;

import com.example.invoice.config.MaterialTermProperties;
import com.example.invoice.model.vo.InvoiceExtractVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 材料费术语归一化器 代码级后处理兜底 不加延迟不加字段
 * 对无中文的纯英文/乱码物料名做术语表匹配 命中归一化为标准中文名；修正常见手写单位误写
 */
@Component
public class MaterialTermNormalizer {

    /** 常见手写单位误写修正 */
    private static final Map<String, String> UNIT_FIX = Map.of(
            "par", "pair", "prs", "pair", "pc", "pcs");

    /** 词边界正则 预编译 pattern→标准名 */
    private final List<Map.Entry<Pattern, String>> compiled = new ArrayList<>();

    public MaterialTermNormalizer(MaterialTermProperties properties) {
        for (MaterialTermProperties.MaterialTerm term : properties.getMaterialTerms()) {
            for (String p : term.getPatterns()) {
                compiled.add(Map.entry(
                        Pattern.compile("\\b" + Pattern.quote(p.toLowerCase()) + "\\b"),
                        term.getStandard()));
            }
        }
    }

    /**
     * 对整份提取结果做术语归一化 仅材料费场景调用
     */
    public void normalize(InvoiceExtractVO vo) {
        if (vo == null || vo.getInvoices() == null) {
            return;
        }
        for (InvoiceExtractVO.InvoiceItem inv : vo.getInvoices()) {
            if (inv.getItems() == null) {
                continue;
            }
            for (InvoiceExtractVO.ItemEntry item : inv.getItems()) {
                fixUnit(item);
                normalizeName(item);
            }
        }
    }

    /** 单位误写修正 */
    private void fixUnit(InvoiceExtractVO.ItemEntry item) {
        if (item.getUnit() != null) {
            String fixed = UNIT_FIX.get(item.getUnit().trim().toLowerCase());
            if (fixed != null) {
                item.setUnit(fixed);
            }
        }
    }

    /** 物料名归一化 仅处理无中文的纯英文/乱码名 已是中文名说明模型已完成定名 */
    private void normalizeName(InvoiceExtractVO.ItemEntry item) {
        String name = item.getName();
        if (name == null || name.isBlank() || hasCjk(name)) {
            return;
        }
        String standard = match(name);
        if (standard != null) {
            item.setName(standard);
        }
    }

    /** 按条目顺序做词边界匹配 返回首个命中的标准名 */
    private String match(String name) {
        String lower = name.toLowerCase();
        for (Map.Entry<Pattern, String> e : compiled) {
            if (e.getKey().matcher(lower).find()) {
                return e.getValue();
            }
        }
        return null;
    }

    private boolean hasCjk(String s) {
        return s.codePoints().anyMatch(cp -> cp >= 0x4E00 && cp <= 0x9FFF);
    }
}
