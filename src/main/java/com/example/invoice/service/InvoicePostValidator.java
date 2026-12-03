package com.example.invoice.service;

import com.example.invoice.model.vo.InvoiceExtractVO;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * 响应后校验 只出警告不重试不扣分：明细求和≈总价、日期合法性
 */
@Component
public class InvoicePostValidator {

    /** 明细求和容差 超出判定为不一致 */
    private static final double SUM_TOLERANCE = 1.0;

    /**
     * 校验并返回警告列表
     */
    public List<String> validate(InvoiceExtractVO vo) {
        List<String> warnings = new ArrayList<>();
        if (vo.getInvoices() == null || vo.getInvoices().isEmpty()) {
            warnings.add("票据列表为空");
            return warnings;
        }
        for (int i = 0; i < vo.getInvoices().size(); i++) {
            InvoiceExtractVO.InvoiceItem inv = vo.getInvoices().get(i);
            String prefix = "第" + (i + 1) + "张";
            checkDate(inv.getDate(), prefix, warnings);
            checkRows(inv, prefix, warnings);
            checkSum(inv, prefix, warnings);
        }
        return warnings;
    }

    /** 行级算术容差 计重商品舍入差最大约0.005 */
    private static final double ROW_TOLERANCE = 0.1;

    /** 行级算术哨兵：数量×单价≈行金额 跨商品配对错误必然破坏行内算术 */
    private void checkRows(InvoiceExtractVO.InvoiceItem inv, String prefix, List<String> warnings) {
        if (inv.getItems() == null) {
            return;
        }
        for (int j = 0; j < inv.getItems().size(); j++) {
            InvoiceExtractVO.ItemEntry item = inv.getItems().get(j);
            if (item.getQuantity() == null || item.getUnitPrice() == null || item.getAmount() == null) {
                continue;
            }
            double expected = item.getQuantity() * item.getUnitPrice();
            if (Math.abs(expected - item.getAmount()) > ROW_TOLERANCE) {
                warnings.add(prefix + "第" + (j + 1) + "行：数量" + format(item.getQuantity()) + "×单价"
                        + format(item.getUnitPrice()) + "=" + format(expected) + "与金额" + format(item.getAmount())
                        + "不符，疑似数字配对错误，请人工核对");
            }
        }
    }

    /** 日期合法性与未来日期校验 */
    private void checkDate(String date, String prefix, List<String> warnings) {
        if (date == null || date.isBlank()) {
            return;
        }
        try {
            if (LocalDate.parse(date.trim()).isAfter(LocalDate.now())) {
                warnings.add(prefix + "日期晚于当前日期：" + date);
            }
        } catch (DateTimeParseException e) {
            warnings.add(prefix + "日期格式非法：" + date);
        }
    }

    /** 明细求和校验 */
    private void checkSum(InvoiceExtractVO.InvoiceItem inv, String prefix, List<String> warnings) {
        if (inv.getItems() == null || inv.getItems().isEmpty() || inv.getTotalAmount() == null) {
            return;
        }
        double sum = inv.getItems().stream()
                .map(InvoiceExtractVO.ItemEntry::getAmount)
                .filter(v -> v != null)
                .mapToDouble(Double::doubleValue)
                .sum();
        double diff = Math.abs(inv.getTotalAmount() - sum);
        if (diff > SUM_TOLERANCE) {
            warnings.add(prefix + "：明细合计" + format(sum) + "与总金额" + format(inv.getTotalAmount()) + "相差" + format(diff));
        }
    }

    private String format(double v) {
        double r = Math.round(v * 100.0) / 100.0;
        return r % 1 == 0 ? String.valueOf((long) r) : String.valueOf(r);
    }
}
