package com.example.invoice.controller;

import com.example.invoice.common.Result;
import com.example.invoice.common.TimingFilter;
import com.example.invoice.model.dto.SaveReceiptRequest;
import com.example.invoice.model.vo.InvoiceExtractVO;
import com.example.invoice.model.vo.SaveReceiptResult;
import com.example.invoice.service.InvoiceExtractService;
import com.example.invoice.service.ReceiptSaveService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/invoice")
public class InvoiceController {

    private final InvoiceExtractService invoiceExtractService;
    private final ReceiptSaveService receiptSaveService;

    public InvoiceController(InvoiceExtractService invoiceExtractService,
                             ReceiptSaveService receiptSaveService) {
        this.invoiceExtractService = invoiceExtractService;
        this.receiptSaveService = receiptSaveService;
    }

    /**
     * 发票识别提取接口 一次请求=一张票据 多文件为同一长票据的连续分段（自上而下顺序）
     * @param files 票据分段图片/PDF 1-5张 按top→bottom顺序append
     * @param feeType 费用类型 中英文均可 LODGING(住宿费)/MEAL(餐饮费)/TRANSPORT(交通费)/MATERIAL(材料费)
     * @param country 国家/地区 ISO 3166-1两位字母代码 如PH/CN/US 作为日期/历法判定先验
     * @param currency 可选 币种ISO 4217代码 如PHP/CNY/USD 未传时由country推导
     */
    @PostMapping("/extract")
    public Result<InvoiceExtractVO> extract(@RequestPart("files") List<MultipartFile> files,
                                            @RequestParam("feeType") String feeType,
                                            @RequestParam("country") String country,
                                            @RequestParam(value = "currency", required = false) String currency,
                                            @org.springframework.security.core.annotation.AuthenticationPrincipal
                                            com.example.invoice.security.CurrentUser user,
                                            HttpServletRequest request) {
        // 进入Controller时multipart已解析完毕 与Filter入口时间戳之差即文件上传+解析耗时
        long uploadCost = System.currentTimeMillis() - (long) request.getAttribute(TimingFilter.ATTR_REQUEST_START);
        // 租户取自JWT令牌（演示模式无认证时为null=基线） 请求参数中的租户标识一律不采信
        Long tenantId = user == null ? null : user.tenantId();
        InvoiceExtractVO vo = invoiceExtractService.extractInvoice(files, feeType, country, currency, uploadCost, tenantId);
        // 标记业务处理完成点 供Filter统计响应写出耗时
        request.setAttribute(TimingFilter.ATTR_SERVICE_END, System.currentTimeMillis());
        return Result.success(vo);
    }

    /**
     * 凭证保存接口 前端"确认核算"后调用
     * 写入 OCR_RECEIPT 并触发向量化 同时返回疑似重复凭证列表
     * 租户/用户一律取自JWT 请求体中的租户标识不采信
     */
    @PostMapping("/receipt")
    public Result<SaveReceiptResult> saveReceipt(@RequestBody SaveReceiptRequest req,
                                                 @org.springframework.security.core.annotation.AuthenticationPrincipal
                                                 com.example.invoice.security.CurrentUser user) {
        // 演示模式无认证时 user 为 null 由 service 统一校验并抛出可读错误
        Long tenantId = user == null ? null : user.tenantId();
        Long userId = user == null ? null : user.userId();
        return Result.success(receiptSaveService.save(tenantId, userId, req));
    }
}
