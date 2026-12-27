package com.exam.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖轻量 JSON 解析器（支持对象、数组、字符串转义、数字、布尔与 null）。
 * 用于批量答题事件、考点离线包与考题导入等场景，避免引入第三方 JSON 库。
 */
public final class JsonParser {
    private final String s;
    private int pos = 0;

    private JsonParser(String s) { this.s = s; }

    public static Object parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        JsonParser p = new JsonParser(text);
        Object v = p.value();
        p.skipWs();
        return v;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> parseObjectList(String text) {
        Object v = parse(text);
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List) {
            for (Object item : (List<?>) v) {
                if (item instanceof Map) out.add((Map<String, Object>) item);
            }
        } else if (v instanceof Map) {
            out.add((Map<String, Object>) v);
        }
        return out;
    }

    private void skipWs() {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
    }

    private Object value() {
        skipWs();
        if (pos >= s.length()) return null;
        char c = s.charAt(pos);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (c == 't' && s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
        if (c == 'f' && s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
        if (c == 'n' && s.startsWith("null", pos)) { pos += 4; return null; }
        return number();
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        pos++; // {
        skipWs();
        if (pos < s.length() && s.charAt(pos) == '}') { pos++; return m; }
        while (pos < s.length()) {
            skipWs();
            String key = string();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ':') pos++;
            m.put(key, value());
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; break; }
            break;
        }
        return m;
    }

    private List<Object> array() {
        List<Object> list = new ArrayList<>();
        pos++; // [
        skipWs();
        if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
        while (pos < s.length()) {
            list.add(value());
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; break; }
            break;
        }
        return list;
    }

    private String string() {
        skipWs();
        if (pos >= s.length() || s.charAt(pos) != '"') return "";
        pos++;
        StringBuilder sb = new StringBuilder();
        while (pos < s.length()) {
            char c = s.charAt(pos++);
            if (c == '"') break;
            if (c == '\\' && pos < s.length()) {
                char e = s.charAt(pos++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 <= s.length()) {
                            try { sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16)); }
                            catch (NumberFormatException ignored) {}
                            pos += 4;
                        }
                        break;
                    default: sb.append(e);
                }
            } else sb.append(c);
        }
        return sb.toString();
    }

    private Object number() {
        int start = pos;
        while (pos < s.length() && (Character.isDigit(s.charAt(pos))
                || s.charAt(pos) == '-' || s.charAt(pos) == '.' || s.charAt(pos) == 'e'
                || s.charAt(pos) == 'E' || s.charAt(pos) == '+')) pos++;
        if (start == pos) { pos++; return 0; }
        String num = s.substring(start, pos);
        try {
            if (num.contains(".") || num.contains("e") || num.contains("E")) return Double.parseDouble(num);
            return Long.parseLong(num);
        } catch (NumberFormatException e) {
            return num;
        }
    }
}
