package app.http;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 純位元組層級的 multipart/form-data 解析器。
 * 直接在 byte[] 上搜尋 boundary，避免將二進位圖片轉成字串導致資料毀損。
 */
public final class MultipartParser {

    /**
     * 封裝解析後的單一上傳欄位（filePart = 表單中的單一檔案或欄位內容）。
     */
    public record MultipartFile(String fieldName, String fileName, String contentType, byte[] bytes) {
    }

    private static final byte[] HEADER_SEPARATOR = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);

    private MultipartParser() {
    }

    /**
     * 解析 multipart/form-data 請求內的所有欄位（包含檔案與文字欄位）。
     */
    public static Map<String, MultipartFile> parseAll(byte[] body, String contentTypeHeader) {
        String boundary = extractBoundary(contentTypeHeader);
        byte[] boundaryMarker = ("--" + boundary).getBytes(StandardCharsets.US_ASCII);
        Map<String, MultipartFile> parts = new LinkedHashMap<>();

        int searchFrom = indexOfBytes(body, boundaryMarker, 0);
        while (searchFrom >= 0) {
            int partStart = skipLineBreakAfterBoundary(body, searchFrom + boundaryMarker.length);
            if (partStart < 0) {
                break; // 遇到結束標記 "--" 或結尾
            }
            int nextBoundary = indexOfBytes(body, boundaryMarker, partStart);
            if (nextBoundary < 0) {
                break;
            }
            parseSinglePart(body, partStart, nextBoundary)
                    .ifPresent(part -> parts.putIfAbsent(part.fieldName(), part));
            searchFrom = nextBoundary;
        }
        return parts;
    }

    /**
     * 從 Content-Type 標頭解析 boundary，並擷取指定欄位名稱的檔案內容。
     */
    public static Optional<MultipartFile> extractFile(byte[] body, String contentTypeHeader, String targetField) {
        return Optional.ofNullable(parseAll(body, contentTypeHeader).get(targetField));
    }

    private static String extractBoundary(String contentTypeHeader) {
        if (contentTypeHeader == null || !contentTypeHeader.toLowerCase().contains("multipart/form-data")) {
            throw new IllegalArgumentException("Content-Type 必須為 multipart/form-data");
        }
        for (String segment : contentTypeHeader.split(";")) {
            String trimmed = segment.trim();
            if (trimmed.toLowerCase().startsWith("boundary=")) {
                String value = trimmed.substring("boundary=".length()).trim();
                return stripQuotes(value);
            }
        }
        throw new IllegalArgumentException("multipart/form-data 缺少 boundary 參數");
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    // 判斷 boundary 後方是否為 "--"（代表整個 multipart 結尾），否則跳過 \r\n 進入標頭區
    private static int skipLineBreakAfterBoundary(byte[] body, int pos) {
        if (pos + 1 < body.length && body[pos] == '-' && body[pos + 1] == '-') {
            return -1;
        }
        if (pos + 1 < body.length && body[pos] == '\r' && body[pos + 1] == '\n') {
            return pos + 2;
        }
        if (pos < body.length && body[pos] == '\n') {
            return pos + 1;
        }
        return -1;
    }

    private static Optional<MultipartFile> parseSinglePart(byte[] body, int partStart, int nextBoundary) {
        int headerEnd = indexOfBytes(body, HEADER_SEPARATOR, partStart);
        if (headerEnd < 0 || headerEnd >= nextBoundary) {
            return Optional.empty();
        }
        String rawHeaders = new String(body, partStart, headerEnd - partStart, StandardCharsets.UTF_8);
        Map<String, String> headers = parseHeaders(rawHeaders);
        String disposition = headers.getOrDefault("content-disposition", "");
        String fieldName = extractDispositionParam(disposition, "name");
        if (fieldName == null) {
            return Optional.empty();
        }
        String fileName = extractDispositionParam(disposition, "filename");
        String contentType = headers.getOrDefault("content-type", "application/octet-stream");

        int payloadStart = headerEnd + HEADER_SEPARATOR.length;
        int payloadEnd = trimTrailingCrlf(body, payloadStart, nextBoundary);
        byte[] fileBytes = Arrays.copyOfRange(body, payloadStart, payloadEnd);
        return Optional.of(new MultipartFile(fieldName, fileName, contentType, fileBytes));
    }

    private static Map<String, String> parseHeaders(String rawHeaders) {
        Map<String, String> map = new HashMap<>();
        for (String line : rawHeaders.split("\r?\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                map.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
            }
        }
        return map;
    }

    private static String extractDispositionParam(String disposition, String paramName) {
        String prefix = paramName + "=";
        for (String segment : disposition.split(";")) {
            String trimmed = segment.trim();
            if (trimmed.toLowerCase().startsWith(prefix)) {
                return stripQuotes(trimmed.substring(prefix.length()).trim());
            }
        }
        return null;
    }

    // multipart 規範在每個 part 資料尾端、下一個 boundary 前會多加一組 \r\n，必須切除以免圖片多出 2 bytes
    private static int trimTrailingCrlf(byte[] body, int payloadStart, int nextBoundary) {
        if (nextBoundary - 2 >= payloadStart && body[nextBoundary - 2] == '\r' && body[nextBoundary - 1] == '\n') {
            return nextBoundary - 2;
        }
        if (nextBoundary - 1 >= payloadStart && body[nextBoundary - 1] == '\n') {
            return nextBoundary - 1;
        }
        return nextBoundary;
    }

    private static int indexOfBytes(byte[] data, byte[] pattern, int fromIndex) {
        int maxStart = data.length - pattern.length;
        for (int i = fromIndex; i <= maxStart; i++) {
            if (Arrays.equals(data, i, i + pattern.length, pattern, 0, pattern.length)) {
                return i;
            }
        }
        return -1;
    }
}
