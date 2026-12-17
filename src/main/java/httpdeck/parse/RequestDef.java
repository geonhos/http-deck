package httpdeck.parse;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** .http 파일 안의 요청 하나. 파싱 오류가 있으면 error 가 채워지고 실행하지 않습니다. */
public final class RequestDef {
    public record Capture(String var, String path) {}

    public String id;
    public String name;
    public String file;       // 상대 경로 (/ 구분)
    public int index;         // 파일 안 순번 (1부터)
    public int line;          // 요청 줄 번호
    public String method = "GET";
    public String url = "";
    public final List<String[]> headers = new ArrayList<>();
    public String body = "";
    public Path bodyFile;
    public final List<String> tags = new ArrayList<>();
    public final List<String> expects = new ArrayList<>();
    public final List<Integer> expectLines = new ArrayList<>();
    public final List<Capture> captures = new ArrayList<>();
    public boolean noRedirect;
    public final List<String> warnings = new ArrayList<>();
    public String error;
    public int errorLine;
    public boolean unsupported;
    public String raw = "";   // 요청 원문

    public boolean runnable() { return error == null && !unsupported; }

    void fail(int line, String msg) {
        if (error == null) {
            error = msg;
            errorLine = line;
        }
    }
}
