package com.NTOUMarketplace.backend.image;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

// 三個入口共用張數、大小及解碼檢查，存取權限由各模組決定。
public record ImageUpload(String contentType, byte[] data) {
    private static final long MAX_PIXELS = 16_000_000L;
    public static final long MAX_BYTES = 5L * 1024 * 1024;

    // 拒絕用其他欄名夾帶的檔案，先限制張數再逐張解碼。
    public static List<MultipartFile> files(MultipartHttpServletRequest request,
            String field, int limit) {
        return files(request, field, limit, false);
    }

    public static List<MultipartFile> files(MultipartHttpServletRequest request,
            String field, int limit, boolean optional) {
        var files = request.getFiles(field);
        var allFiles = request.getMultiFileMap();
        if ((files.isEmpty() && (!optional || !allFiles.isEmpty()))
                || files.size() > limit || (!files.isEmpty() && allFiles.size() != 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "請上傳 " + (optional ? 0 : 1) + " 至 " + limit + " 張圖片。");
        }
        return files;
    }

    public static ImageUpload read(MultipartFile file) {
        if (file == null || file.isEmpty()) throw invalidImage();
        checkSize(file.getSize());
        try {
            byte[] data = file.getBytes();
            checkSize(data.length);
            String type = detectType(data);
            String declared = file.getContentType();
            if (type == null || (declared != null && !declared.isBlank() && !type.equalsIgnoreCase(declared))) {
                throw invalidImage();
            }
            return new ImageUpload(type, data);
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException ex) {
            throw invalidImage();
        }
    }

    private static void checkSize(long size) {
        if (size <= 0) throw invalidImage();
        if (size > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "每張圖片不可超過 5 MB。");
        }
    }

    private static ResponseStatusException invalidImage() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "請上傳有效的 JPEG、PNG 或 WebP 靜態圖片。");
    }

    // PNG 的 acTL 必須出現在第一段像素資料之前，避免只驗證動畫封面。
    private static boolean animatedPng(byte[] data) {
        var input = ByteBuffer.wrap(data);
        int offset = 8;
        while (data.length - offset >= 12) {
            int length = input.getInt(offset);
            if (length < 0 || length > data.length - offset - 12) return true;
            String chunk = tag(data, offset + 4);
            if (chunk.equals("acTL") || chunk.equals("fcTL") || chunk.equals("fdAT")) return true;
            if (chunk.equals("IEND")) break;
            offset += 12 + length;
        }
        return false;
    }

    private static String detectType(byte[] data) throws IOException {
        if (data.length >= 12 && tag(data, 0).equals("RIFF") && tag(data, 8).equals("WEBP")) {
            if (!validWebP(data)) return null;
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                String type = switch (reader.getFormatName()) {
                    case "WebP", "webp", "WEBP" -> "image/webp";
                    case "JPEG" -> "image/jpeg";
                    case "png", "PNG" -> animatedPng(data) ? null : "image/png";
                    default -> null;
                };
                if (type == null) return null;
                var warning = new java.util.concurrent.atomic.AtomicBoolean();
                reader.addIIOReadWarningListener((source, message) -> warning.set(true));
                reader.setInput(input, false, true);
                // WebP 可能先配置完整影格，不能只依賴縮圖參數限制記憶體。
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "圖片解析度過高，請縮小至 1,600 萬像素以內。");
                }
                // 縮小解碼輸出，避免高解析度原圖一次佔用大量記憶體。
                var params = reader.getDefaultReadParam();
                int step = Math.max(reader.getWidth(0), reader.getHeight(0)) / 1200 + 1;
                params.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, params) == null || warning.get() ? null : type;
            } catch (ResponseStatusException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                return null;
            } finally {
                reader.dispose();
            }
        }
    }

    private static String tag(byte[] data, int offset) {
        return new String(data, offset, 4, StandardCharsets.US_ASCII);
    }

    // 先排除動畫和不完整的容器，再交由 ImageIO 解碼靜態圖。
    private static boolean validWebP(byte[] data) {
        var buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buffer.getInt(4) != data.length - 8) return false;
        int offset = 12;
        boolean frame = false;
        while (offset < data.length) {
            if (data.length - offset < 8) return false;
            String kind = tag(data, offset);
            int size = buffer.getInt(offset + 4);
            int start = offset + 8;
            if (size < 0 || size > data.length - start) return false;
            if (kind.equals("VP8X")) {
                if (offset != 12 || size != 10 || (data[start] & 2) != 0) return false;
            } else if (kind.equals("ANMF") || kind.equals("ANIM")) {
                return false;
            } else if (kind.equals("VP8 ") || kind.equals("VP8L")) {
                if (frame || !hasFrame(buffer, offset, start + size)) return false;
                frame = true;
            }
            offset = start + size + (size & 1);
        }
        return frame && offset == data.length;
    }

    private static boolean hasFrame(ByteBuffer buffer, int offset, int end) {
        byte[] data = buffer.array();
        if (end - offset < 8) return false;
        int size = buffer.getInt(offset + 4);
        int start = offset + 8;
        if (size < 0 || size > end - start) return false;
        return switch (tag(data, offset)) {
            case "VP8L" -> size > 5 && data[start] == 0x2f && (data[start + 4] & 0xe0) == 0;
            case "VP8 " -> size > 10 && (data[start] & 1) == 0
                    && data[start + 3] == (byte) 0x9d && data[start + 4] == 1 && data[start + 5] == 0x2a
                    && (buffer.getShort(start + 6) & 0x3fff) > 0 && (buffer.getShort(start + 8) & 0x3fff) > 0;
            default -> false;
        };
    }
}
