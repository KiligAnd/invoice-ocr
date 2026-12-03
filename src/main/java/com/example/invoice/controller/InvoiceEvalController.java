package com.example.invoice.controller;

import com.example.invoice.model.vo.InvoiceExtractVO;
import com.example.invoice.service.InvoiceExtractService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 回归评估端点 仅ark.eval-enabled=true时注册 手动触发 产生真实模型调用费用
 * fixture目录约定：每张票据文件(xxx.jpg/png/pdf)+同名期望文件(xxx.expected.json)
 * 期望文件字段：feeType/country/currency(可选)、totalAmount、itemCount、maxWarnings、minTranslatedRatio 均可选
 * 用于提示词/参数变更前后的量化对比 分数不降才合入
 */
@RestController
@RequestMapping("/invoice")
@ConditionalOnProperty(prefix = "ark", name = "eval-enabled", havingValue = "true")
public class InvoiceEvalController {

    private final InvoiceExtractService invoiceExtractService;
    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final List<String> TICKET_SUFFIX = List.of("jpg", "jpeg", "png", "bmp", "pdf");

    public InvoiceEvalController(InvoiceExtractService invoiceExtractService) {
        this.invoiceExtractService = invoiceExtractService;
    }

    @Data
    public static class EvalReport {
        private String promptVersion;
        private Integer totalCount;
        private Integer passCount;
        private List<TicketResult> tickets = new ArrayList<>();
    }

    @Data
    public static class TicketResult {
        private String file;
        private boolean pass;
        private Double actualTotal;
        private Integer actualItemCount;
        private Integer actualWarnings;
        private Double translatedRatio;
        private Long modelMs;
        private List<String> checks = new ArrayList<>();
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Expected {
        private String feeType;
        private String country;
        private String currency;
        private Double totalAmount;
        private Integer itemCount;
        private Integer maxWarnings;
        private Double minTranslatedRatio;
    }

    /**
     * 遍历目录执行回归评估 单文件单票据语义
     */
    @PostMapping("/eval")
    public EvalReport eval(@RequestParam("dir") String dir) throws IOException {
        Path root = Path.of(dir);
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("目录不存在：" + dir);
        }
        List<Path> tickets = Arrays.stream(root.toFile().listFiles())
                .filter(File::isFile)
                .filter(f -> {
                    String n = f.getName().toLowerCase();
                    return TICKET_SUFFIX.stream().anyMatch(n::endsWith);
                })
                .map(File::toPath)
                .sorted()
                .toList();
        EvalReport report = new EvalReport();
        report.setPromptVersion(InvoiceExtractService.PROMPT_VERSION);
        int pass = 0;
        for (Path ticket : tickets) {
            String base = ticket.getFileName().toString().replaceFirst("\\.[^.]+$", "");
            Path expectedFile = root.resolve(base + ".expected.json");
            if (!Files.exists(expectedFile)) {
                continue; // 无期望文件的跳过
            }
            Expected exp = mapper.readValue(expectedFile.toFile(), Expected.class);
            TicketResult r = evaluate(ticket, exp);
            report.getTickets().add(r);
            if (r.isPass()) {
                pass++;
            }
        }
        report.setTotalCount(report.getTickets().size());
        report.setPassCount(pass);
        return report;
    }

    private TicketResult evaluate(Path ticket, Expected exp) {
        TicketResult r = new TicketResult();
        r.setFile(ticket.getFileName().toString());
        try {
            MultipartFile mf = new FilePart(ticket);
            // 回归评估固定跑官方基线（tenantId=null 走基线解析）
            InvoiceExtractVO vo = invoiceExtractService.extractInvoice(
                    List.of(mf), exp.getFeeType(), exp.getCountry(), exp.getCurrency(), 0, null);
            r.setActualTotal(firstInvoice(vo) == null || firstInvoice(vo).getTotalAmount() == null
                    ? null : firstInvoice(vo).getTotalAmount());
            r.setActualItemCount(firstInvoice(vo) == null || firstInvoice(vo).getItems() == null
                    ? 0 : firstInvoice(vo).getItems().size());
            r.setActualWarnings(vo.getWarnings() == null ? 0 : vo.getWarnings().size());
            r.setTranslatedRatio(translatedRatio(vo));
            r.setModelMs(vo.getTimingInfo() == null ? null : vo.getTimingInfo().getModelMs());
            // 检查1 票据列表非空
            check(r, firstInvoice(vo) != null, "票据列表为空");
            // 检查2 总额
            if (exp.getTotalAmount() != null) {
                check(r, r.getActualTotal() != null && Math.abs(r.getActualTotal() - exp.getTotalAmount()) <= 1.0,
                        "总额期望" + exp.getTotalAmount() + "实际" + r.getActualTotal());
            }
            // 检查3 明细行数
            if (exp.getItemCount() != null) {
                check(r, exp.getItemCount().equals(r.getActualItemCount()),
                        "行数期望" + exp.getItemCount() + "实际" + r.getActualItemCount());
            }
            // 检查4 警告数上限
            if (exp.getMaxWarnings() != null) {
                check(r, r.getActualWarnings() <= exp.getMaxWarnings(),
                        "警告数" + r.getActualWarnings() + "超上限" + exp.getMaxWarnings());
            }
            // 检查5 译名覆盖率
            if (exp.getMinTranslatedRatio() != null) {
                check(r, r.getTranslatedRatio() != null && r.getTranslatedRatio() >= exp.getMinTranslatedRatio(),
                        "译名覆盖率" + r.getTranslatedRatio() + "低于" + exp.getMinTranslatedRatio());
            }
        } catch (Exception e) {
            r.getChecks().add("执行异常：" + e.getMessage());
        }
        r.setPass(r.getChecks().isEmpty());
        return r;
    }

    private void check(TicketResult r, boolean ok, String message) {
        if (!ok) {
            r.getChecks().add(message);
        }
    }

    private InvoiceExtractVO.InvoiceItem firstInvoice(InvoiceExtractVO vo) {
        return vo.getInvoices() == null || vo.getInvoices().isEmpty() ? null : vo.getInvoices().get(0);
    }

    /** 含中文名的明细行占比 */
    private Double translatedRatio(InvoiceExtractVO vo) {
        InvoiceExtractVO.InvoiceItem inv = firstInvoice(vo);
        if (inv == null || inv.getItems() == null || inv.getItems().isEmpty()) {
            return null;
        }
        long hit = inv.getItems().stream()
                .filter(i -> i.getName() != null && i.getName().codePoints()
                        .anyMatch(cp -> cp >= 0x4E00 && cp <= 0x9FFF))
                .count();
        return (double) hit / inv.getItems().size();
    }

    /** 字节背书的MultipartFile实现 仅供评估端点包装本地文件 */
    private static class FilePart implements MultipartFile {
        private final String name;
        private final byte[] bytes;

        FilePart(Path path) throws IOException {
            this.name = path.getFileName().toString();
            this.bytes = Files.readAllBytes(path);
        }

        @Override
        public String getName() {
            return "files";
        }

        @Override
        public String getOriginalFilename() {
            return name;
        }

        @Override
        public String getContentType() {
            return "application/octet-stream";
        }

        @Override
        public boolean isEmpty() {
            return bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            try (OutputStream os = new FileOutputStream(dest)) {
                os.write(bytes);
            }
        }

        @Override
        public void transferTo(java.nio.file.Path dest) throws IOException {
            Files.write(dest, bytes);
        }
    }
}
