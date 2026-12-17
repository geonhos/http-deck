package httpdeck.assertion;

import java.util.List;

/** 검증에 쓰는 응답. headers는 [이름, 값] 쌍입니다. */
public record ResponseData(int status, List<String[]> headers, String body, long timeMs) {
    /** 이름이 같은(대소문자 무시) 헤더 값을 ", "로 이어 붙여 돌려줍니다. 없으면 null. */
    public String header(String name) {
        StringBuilder sb = null;
        for (String[] h : headers) {
            if (h[0].equalsIgnoreCase(name)) {
                if (sb == null) sb = new StringBuilder(h[1]);
                else sb.append(", ").append(h[1]);
            }
        }
        return sb == null ? null : sb.toString();
    }
}
