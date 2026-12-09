package app.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 輕量級純標準庫 JSON 工具，提供字串跳脫與遞迴下降解析（避免引入外部依賴）。
 */
public final class JsonHelper {

    private JsonHelper() {
    }

    /**
     * 將文字跳脫並加上雙引號，確保組裝出來的 JSON 格式合法。
     */
    public static String quote(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            appendEscapedChar(sb, text.charAt(i));
        }
        sb.append('"');
        return sb.toString();
    }

    private static void appendEscapedChar(StringBuilder sb, char ch) {
        switch (ch) {
            case '"' -> sb.append("\\\"");
            case '\\' -> sb.append("\\\\");
            case '\b' -> sb.append("\\b");
            case '\f' -> sb.append("\\f");
            case '\n' -> sb.append("\\n");
            case '\r' -> sb.append("\\r");
            case '\t' -> sb.append("\\t");
            default -> {
                if (ch < 0x20) {
                    sb.append(String.format("\\u%04x", (int) ch));
                } else {
                    sb.append(ch);
                }
            }
        }
    }

    /**
     * 解析 JSON 字串為 Java 原生物件（Map、List、String、Number、Boolean、null）。
     */
    public static Object parse(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("JSON 內容不可為空");
        }
        Parser parser = new Parser(json);
        Object value = parser.parseValue();
        parser.skipWhitespace();
        if (!parser.isAtEnd()) {
            throw new IllegalArgumentException("JSON 結尾有多餘字元，位置: " + parser.pos);
        }
        return value;
    }

    /**
     * 安全取得巢狀 Map 欄位，避免每層手動強轉造成冗長程式碼。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object obj) {
        return (obj instanceof Map<?, ?> map) ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object obj) {
        return (obj instanceof List<?> list) ? (List<Object>) list : null;
    }

    public static String asString(Object obj, String fallback) {
        return (obj instanceof String s) ? s : fallback;
    }

    public static int asInt(Object obj, int fallback) {
        return (obj instanceof Number n) ? n.intValue() : fallback;
    }

    public static double asDouble(Object obj, double fallback) {
        return (obj instanceof Number n) ? n.doubleValue() : fallback;
    }

    /**
     * 將 Java 原生物件（Map、List、String、Number、Boolean、null）序列化為合法 JSON 字串。
     */
    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        writeJsonValue(sb, value);
        return sb.toString();
    }

    private static void writeJsonValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            sb.append(quote(s));
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            writeJsonMap(sb, map);
        } else if (value instanceof List<?> list) {
            writeJsonList(sb, list);
        } else {
            sb.append(quote(String.valueOf(value)));
        }
    }

    private static void writeJsonMap(StringBuilder sb, Map<?, ?> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(quote(String.valueOf(entry.getKey()))).append(':');
            writeJsonValue(sb, entry.getValue());
        }
        sb.append('}');
    }

    private static void writeJsonList(StringBuilder sb, List<?> list) {
        sb.append('[');
        boolean first = true;
        for (Object item : list) {
            if (!first) sb.append(',');
            first = false;
            writeJsonValue(sb, item);
        }
        sb.append(']');
    }

    private static final class Parser {
        private final String src;
        private int pos = 0;

        Parser(String src) {
            this.src = src;
        }

        boolean isAtEnd() {
            return pos >= src.length();
        }

        void skipWhitespace() {
            while (!isAtEnd() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
        }

        Object parseValue() {
            skipWhitespace();
            if (isAtEnd()) {
                throw new IllegalArgumentException("預期 JSON 值但已達結尾");
            }
            return switch (src.charAt(pos)) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            pos++; // consume '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (!isAtEnd() && src.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (!isAtEnd()) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWhitespace();
                if (!isAtEnd() && src.charAt(pos) == ',') {
                    pos++;
                    continue;
                }
                expect('}');
                return map;
            }
            throw new IllegalArgumentException("JSON 物件未正確關閉");
        }

        private List<Object> parseArray() {
            pos++; // consume '['
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (!isAtEnd() && src.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (!isAtEnd()) {
                list.add(parseValue());
                skipWhitespace();
                if (!isAtEnd() && src.charAt(pos) == ',') {
                    pos++;
                    continue;
                }
                expect(']');
                return list;
            }
            throw new IllegalArgumentException("JSON 陣列未正確關閉");
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (!isAtEnd()) {
                char c = src.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    sb.append(parseEscape());
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("JSON 字串未正確結束");
        }

        private char parseEscape() {
            if (isAtEnd()) {
                throw new IllegalArgumentException("JSON 跳脫序列不完整");
            }
            char esc = src.charAt(pos++);
            return switch (esc) {
                case '"', '\\', '/' -> esc;
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> parseUnicode();
                default -> throw new IllegalArgumentException("無效的跳脫字元: \\" + esc);
            };
        }

        private char parseUnicode() {
            if (pos + 4 > src.length()) {
                throw new IllegalArgumentException("Unicode 跳脫長度不足");
            }
            String hex = src.substring(pos, pos + 4);
            pos += 4;
            return (char) Integer.parseInt(hex, 16);
        }

        private Boolean parseBoolean() {
            if (src.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (src.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("無效的布林值，位置: " + pos);
        }

        private Object parseNull() {
            if (src.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new IllegalArgumentException("無效的 null 值，位置: " + pos);
        }

        private Number parseNumber() {
            int start = pos;
            while (!isAtEnd()) {
                char c = src.charAt(pos);
                if ("-0123456789.eE+".indexOf(c) >= 0) {
                    pos++;
                } else {
                    break;
                }
            }
            String numStr = src.substring(start, pos);
            if (numStr.isEmpty()) {
                throw new IllegalArgumentException("無效的數值，位置: " + start);
            }
            // 使用 if/else 回傳包裝型別，避免三元運算子發生數值自動提升（Long 被轉為 Double）
            if (numStr.contains(".") || numStr.contains("e") || numStr.contains("E")) {
                return Double.valueOf(numStr);
            }
            return Long.valueOf(numStr);
        }

        private void expect(char expected) {
            if (isAtEnd() || src.charAt(pos) != expected) {
                throw new IllegalArgumentException("預期字元 '" + expected + "'，位置: " + pos);
            }
            pos++;
        }
    }
}
