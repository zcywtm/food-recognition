package app.util;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * 透過 JDK 內建 ImageIO 自動縮放與壓縮上傳圖片，減少送往 Gemini API 的傳輸與推論耗時。
 */
public final class ImageCompressor {

    /**
     * 封裝壓縮結果（compressed = 是否實際套用了壓縮與縮放）。
     */
    public record CompressedImage(byte[] bytes, String mimeType, boolean compressed) {
    }

    // 長邊限制為 1280px，對食物辨識與份量判斷已足夠清晰，且可大幅減少高畫素手機照片的 Base64 體積
    private static final int MAX_DIMENSION_PX = 1280;
    private static final int SKIP_COMPRESS_THRESHOLD_BYTES = 300 * 1024;
    private static final float JPEG_QUALITY = 0.82f;

    private ImageCompressor() {
    }

    /**
     * 若圖片尺寸過大或體積超過門檻則進行縮放並轉為 JPEG；若遇不支援格式（如 WebP）則安全退回原圖。
     */
    public static CompressedImage compressIfNeeded(byte[] rawBytes, String originalMimeType) {
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(rawBytes));
            if (source == null) {
                // JDK 標準 ImageIO 原生不支援 WebP/HEIC 等格式，回傳 null 時直接保留原圖交給 Gemini 處理
                return new CompressedImage(rawBytes, originalMimeType, false);
            }

            boolean needsResize = source.getWidth() > MAX_DIMENSION_PX || source.getHeight() > MAX_DIMENSION_PX;
            if (!needsResize && rawBytes.length <= SKIP_COMPRESS_THRESHOLD_BYTES) {
                return new CompressedImage(rawBytes, originalMimeType, false);
            }

            BufferedImage resizedRgb = resizeToRgb(source);
            byte[] jpegBytes = encodeJpeg(resizedRgb);
            if (jpegBytes.length >= rawBytes.length && !needsResize) {
                return new CompressedImage(rawBytes, originalMimeType, false);
            }
            return new CompressedImage(jpegBytes, "image/jpeg", true);
        } catch (Exception e) {
            System.err.println("圖片壓縮階段發生異常，已退回使用原圖 (" + originalMimeType + "): " + e.getMessage());
            return new CompressedImage(rawBytes, originalMimeType, false);
        }
    }

    private static BufferedImage resizeToRgb(BufferedImage source) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        double scale = Math.min(1.0, (double) MAX_DIMENSION_PX / Math.max(srcW, srcH));
        int targetW = Math.max(1, (int) Math.round(srcW * scale));
        int targetH = Math.max(1, (int) Math.round(srcH * scale));

        // 統一轉為 TYPE_INT_RGB 並填白底，避免含透明通道的 PNG 轉成 JPEG 後背景變黑或寫入失敗
        BufferedImage output = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = output.createGraphics();
        try {
            g2d.setColor(Color.WHITE);
            g2d.fillRect(0, 0, targetW, targetH);
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.drawImage(source, 0, 0, targetW, targetH, null);
        } finally {
            g2d.dispose();
        }
        return output;
    }

    private static byte[] encodeJpeg(BufferedImage image) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IllegalStateException("找不到 JDK JPEG ImageWriter");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
            }
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
