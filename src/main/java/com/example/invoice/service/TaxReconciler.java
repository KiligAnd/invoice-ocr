package com.example.invoice.service;

import com.example.invoice.model.vo.InvoiceExtractVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 勾稽裁决器：读数给模型 算术给代码
 * 1.税率勾稽：vat≈net×rate自洽时锁定总额=net+vat+exempt（免税/零税率额）；
 * 2.2对1仲裁：明细求和与total一致时，计税区读数为离群值，只警告不覆盖；
 *   仅当total缺失或与明细求和不一致时，勾稽值才进场裁决；
 * 3.倒挤修正：总额锁定后恰好一行模糊且差额闭合时倒挤该行；多行模糊只警告不改值
 */
@Component
public class TaxReconciler {

    /** 勾稽与倒挤容差 兼容手写末位舍入差 */
    private static final double TOLERANCE = 1.0;
    /** 低于该行级置信度视为模糊行 */
    private static final int FUZZY_CONFIDENCE = 60;

    /**
     * 对单张票据执行勾稽裁决 返回修正留痕列表
     */
    public List<String> reconcile(InvoiceExtractVO.InvoiceItem inv, double[] vatRates, String prefix) {
        List<String> traces = new ArrayList<>();
        if (vatRates == null || vatRates.length == 0) {
            return traces;
        }
        InvoiceExtractVO.TaxInfo tax = inv.getTaxInfo();
        if (tax == null || tax.getVatAmount() == null || tax.getNetAmount() == null) {
            return traces;
        }
        double vat = tax.getVatAmount();
        double net = tax.getNetAmount();
        Double lockedRate = null;
        for (double rate : vatRates) {
            if (Math.abs(vat - net * rate) <= TOLERANCE) {
                lockedRate = rate;
                break;
            }
        }
        // 计税区自身不自洽（non-VAT票/读错/税率不在档案内） 不勾稽 交由求和校验兜底
        if (lockedRate == null) {
            return traces;
        }
        double exempt = tax.getExemptAmount() == null ? 0 : tax.getExemptAmount();
        double lockedTotal = round2(net + vat + exempt);

        // 2对1仲裁：明细求和与total一致时 计税区读数为离群值 禁止覆盖只警告
        Double itemsSum = sumOfItemAmounts(inv);
        if (itemsSum != null && inv.getTotalAmount() != null
                && Math.abs(itemsSum - inv.getTotalAmount()) <= TOLERANCE) {
            if (Math.abs(lockedTotal - inv.getTotalAmount()) > TOLERANCE) {
                traces.add(prefix + "：计税区读数合计" + format(lockedTotal) + "与总额" + format(inv.getTotalAmount())
                        + "不一致，疑似免税行未读入或计税区读数有误，已保留原总额，建议人工核对");
            }
            return traces;
        }

        // 裁决：total缺失或与明细求和不一致 勾稽值进场修正
        if (inv.getTotalAmount() == null || Math.abs(inv.getTotalAmount() - lockedTotal) > TOLERANCE) {
            traces.add(prefix + "：总额勾稽修正 " + format(inv.getTotalAmount()) + "→" + format(lockedTotal)
                    + "（净额" + format(net) + "+税额" + format(vat)
                    + (exempt != 0 ? "+免税额" + format(exempt) : "")
                    + "自洽于税率" + percent(lockedRate) + "）");
            inv.setTotalAmount(lockedTotal);
        }
        backFill(inv, prefix, traces);
        return traces;
    }

    /**
     * 倒挤修正：总额已锚定后 恰好一行模糊且差额闭合才修正 否则不动
     */
    private void backFill(InvoiceExtractVO.InvoiceItem inv, String prefix, List<String> traces) {
        List<InvoiceExtractVO.ItemEntry> items = inv.getItems();
        if (items == null || items.isEmpty() || inv.getTotalAmount() == null) {
            return;
        }
        double knownSum = 0;
        InvoiceExtractVO.ItemEntry fuzzy = null;
        int fuzzyCount = 0;
        for (InvoiceExtractVO.ItemEntry item : items) {
            boolean isFuzzy = item.getAmount() == null
                    || (item.getConfidence() != null && item.getConfidence() < FUZZY_CONFIDENCE);
            if (isFuzzy) {
                fuzzyCount++;
                fuzzy = item;
            } else {
                knownSum += item.getAmount();
            }
        }
        if (fuzzyCount != 1 || fuzzy == null) {
            return; // 无模糊行或多行模糊 不倒挤
        }
        double diff = round2(inv.getTotalAmount() - knownSum);
        if (diff < 0) {
            return; // 差额为负无法闭合 不倒挤
        }
        if (fuzzy.getAmount() == null) {
            traces.add(prefix + "：倒挤补全模糊行金额为" + format(diff) + "（总额" + format(inv.getTotalAmount())
                    + "-已确定行" + format(knownSum) + "）");
            fuzzy.setAmount(diff);
        } else if (Math.abs(fuzzy.getAmount() - diff) > TOLERANCE) {
            traces.add(prefix + "：倒挤修正模糊行金额 " + format(fuzzy.getAmount()) + "→" + format(diff)
                    + "（总额" + format(inv.getTotalAmount()) + "-已确定行" + format(knownSum) + "）");
            fuzzy.setAmount(diff);
        }
        if (fuzzy.getConfidence() != null) {
            fuzzy.setConfidence(Math.max(fuzzy.getConfidence(), FUZZY_CONFIDENCE));
        }
    }

    /** 明细金额求和 全部为null时返回null视为不可用 */
    private Double sumOfItemAmounts(InvoiceExtractVO.InvoiceItem inv) {
        if (inv.getItems() == null || inv.getItems().isEmpty()) {
            return null;
        }
        double sum = 0;
        int count = 0;
        for (InvoiceExtractVO.ItemEntry item : inv.getItems()) {
            if (item.getAmount() != null) {
                sum += item.getAmount();
                count++;
            }
        }
        return count == 0 ? null : round2(sum);
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private String format(Double v) {
        if (v == null) {
            return "null";
        }
        double r = round2(v);
        return r % 1 == 0 ? String.valueOf((long) r) : String.valueOf(r);
    }

    private String percent(double rate) {
        return Math.round(rate * 100) + "%";
    }
}
