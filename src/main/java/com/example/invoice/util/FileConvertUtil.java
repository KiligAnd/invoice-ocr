package com.example.invoice.util;

import com.example.invoice.common.BizException;
import com.example.invoice.config.ArkConfig;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

@Component
public class FileConvertUtil {

    private final ArkConfig arkConfig;
    // 支持的图片后缀
    private static final List<String> IMG_SUFFIX = List.of("jpg", "jpeg", "png", "bmp");
    // 图像优化重编码质量
    private static final float JPEG_QUALITY = 0.85f;

    public FileConvertUtil(ArkConfig arkConfig) {
        this.arkConfig = arkConfig;
    }

    /**
     * 多文件转换为Base64图片列表 按传入顺序拼接
     * 语义：一次请求的所有文件为同一张长票据的连续分段
     */
    public List<String> convertToBase64Img(List<MultipartFile> files) {
        List<String> imgList = new ArrayList<>();
        for (MultipartFile file : files) {
            imgList.addAll(convertToBase64Img(file));
        }
        return imgList;
    }

    /**
     * 将上传文件转换为带MIME头的Base64图片列表
     */
    public List<String> convertToBase64Img(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        String fileName = file.getOriginalFilename();
        if (fileName == null || !fileName.contains(".")) {
            throw new BizException("文件格式不合法");
        }
        String suffix = fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();

        try {
            if (IMG_SUFFIX.contains(suffix)) {
                byte[] bytes = file.getBytes();
                // 图像优化开关开启时：超尺寸降采样+JPEG重编码 失败静默回退原图
                if (imageOptimizeEnabled()) {
                    byte[] optimized = optimizeImage(bytes);
                    if (optimized != null) {
                        return List.of("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(optimized));
                    }
                }
                String mime = "jpg".equals(suffix) ? "jpeg" : suffix;
                return List.of("data:image/" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes));
            } else if ("pdf".equals(suffix)) {
                // PDF逐页转图片
                return pdfToBase64Img(file);
            } else {
                throw new BizException("暂仅支持jpg/png/bmp/pdf格式发票");
            }
        } catch (IOException e) {
            throw new BizException("文件解析失败：" + e.getMessage());
        }
    }

    /**
     * PDF逐页转Base64图片
     */
    private List<String> pdfToBase64Img(MultipartFile file) throws IOException {
        List<String> imgList = new ArrayList<>();
        try (PDDocument document = PDDocument.load(file.getBytes())) {
            int pageCount = document.getNumberOfPages();
            // 页数上限校验 控制单次请求图片数量与调用成本
            if (arkConfig.getPdfMaxPages() != null && pageCount > arkConfig.getPdfMaxPages()) {
                throw new BizException("PDF页数超出上限：共" + pageCount + "页，最多支持" + arkConfig.getPdfMaxPages() + "页");
            }
            PDFRenderer renderer = new PDFRenderer(document);
            for (int i = 0; i < pageCount; i++) {
                BufferedImage image = renderer.renderImageWithDPI(i, arkConfig.getPdfDpi(), ImageType.RGB);
                if (imageOptimizeEnabled()) {
                    // 开关开启时 JPEG重编码显著减小载荷
                    byte[] jpeg = toJpegBytes(scaleDown(image, arkConfig.getImageMaxDimension()));
                    imgList.add("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg));
                } else {
                    ByteArrayOutputStream os = new ByteArrayOutputStream();
                    ImageIO.write(image, "png", os);
                    imgList.add("data:image/png;base64," + Base64.getEncoder().encodeToString(os.toByteArray()));
                }
            }
        }
        return imgList;
    }

    private boolean imageOptimizeEnabled() {
        Integer max = arkConfig.getImageMaxDimension();
        return max != null && max > 0;
    }

    /**
     * 原图字节优化：超尺寸降采样+JPEG重编码 失败返回null由调用方回退原图
     */
    private byte[] optimizeImage(byte[] bytes) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) {
                return null;
            }
            return toJpegBytes(scaleDown(img, arkConfig.getImageMaxDimension()));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 等比降采样 长边不超过maxDim 双线性插值
     */
    private BufferedImage scaleDown(BufferedImage src, int maxDim) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= maxDim && h <= maxDim) {
            return src;
        }
        double ratio = Math.min((double) maxDim / w, (double) maxDim / h);
        int nw = Math.max(1, (int) Math.round(w * ratio));
        int nh = Math.max(1, (int) Math.round(h * ratio));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            // 透明PNG落到RGB先铺白底 避免透明区变黑
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    /**
     * JPEG质量编码
     */
    private byte[] toJpegBytes(BufferedImage img) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(new MemoryCacheImageOutputStream(os));
            writer.write(null, new IIOImage(img, null, null), param);
            return os.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}