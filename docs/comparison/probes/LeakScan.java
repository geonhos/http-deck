import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Searches files for private-env secrets, also after decoding.
 *
 * <pre>java LeakScan.java &lt;http-client.private.env.json&gt; &lt;file or dir&gt;...</pre>
 *
 * Each text is decoded up to 3 rounds of JSON string escapes (a response body is a JSON string inside
 * the run JSON, so one level is not enough), then optionally HTML entities, then optionally
 * percent-encoding with either hex case. A hit prints the decode chain and the surrounding text.
 * Exit code: 0 no hit, 2 at least one hit.
 */
public class LeakScan {
    public static void main(String[] args) throws Exception {
        Map<String, String> secrets = secrets(Files.readString(Path.of(args[0])));
        int hits = 0;
        for (int i = 1; i < args.length; i++) {
            List<Path> files = new ArrayList<>();
            Path p = Path.of(args[i]);
            if (Files.isDirectory(p)) {
                try (Stream<Path> s = Files.walk(p)) {
                    s.filter(Files::isRegularFile).sorted().forEach(files::add);
                }
            } else {
                files.add(p);
            }
            for (Path f : files) {
                hits += scan(f, Files.readString(f, StandardCharsets.UTF_8), secrets);
            }
        }
        System.out.println(hits == 0 ? "LEAK-SCAN: no hit" : "LEAK-SCAN: " + hits + " hit(s)");
        System.exit(hits == 0 ? 0 : 2);
    }

    static int scan(Path file, String text, Map<String, String> secrets) {
        Map<String, String> variants = new LinkedHashMap<>();
        String json = text;
        for (int level = 0; level <= 3; level++) {
            String base = level == 0 ? "raw" : "json" + level;
            variants.put(base, json);
            variants.put(base + "+html", html(json));
            variants.put(base + "+pct", pct(json));
            variants.put(base + "+html+pct", pct(html(json)));
            json = jsonUnescape(json);
        }
        int hits = 0;
        for (Map.Entry<String, String> s : secrets.entrySet()) {
            for (Map.Entry<String, String> v : variants.entrySet()) {
                int at = v.getValue().indexOf(s.getValue());
                if (at >= 0) {
                    String t = v.getValue();
                    String ctx = t.substring(Math.max(0, at - 80), Math.min(t.length(), at + s.getValue().length() + 20))
                            .replace("\n", "\\n");
                    System.out.println("HIT " + file + " secret=" + s.getKey() + " decode=" + v.getKey() + " ctx=..." + ctx + "...");
                    hits++;
                    break; // report the shortest decode chain per secret and file
                }
            }
        }
        return hits;
    }

    static Map<String, String> secrets(String envJson) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(envJson);
        while (m.find()) {
            out.put(m.group(1), jsonUnescape(m.group(2)));
        }
        return out;
    }

    static String jsonUnescape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                sb.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case '/' -> sb.append('/');
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'u' -> {
                    if (i + 4 < s.length() && s.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) {
                        sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    } else {
                        sb.append("\\u");
                    }
                }
                default -> sb.append('\\').append(n);
            }
        }
        return sb.toString();
    }

    static String html(String s) {
        Matcher m = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|amp|lt|gt|quot|apos);").matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String e = m.group(1);
            String r = switch (e) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                default -> new String(Character.toChars(e.startsWith("#x") || e.startsWith("#X")
                        ? Integer.parseInt(e.substring(2), 16) : Integer.parseInt(e.substring(1))));
            };
            m.appendReplacement(sb, Matcher.quoteReplacement(r));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Decodes %XX runs as UTF-8, hex case-insensitive. '+' is left alone. */
    static String pct(String s) {
        StringBuilder sb = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '%' && i + 2 < s.length() && s.substring(i + 1, i + 3).matches("[0-9a-fA-F]{2}")) {
                bytes.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 2;
                continue;
            }
            if (bytes.size() > 0) {
                sb.append(bytes.toString(StandardCharsets.UTF_8));
                bytes.reset();
            }
            sb.append(s.charAt(i));
        }
        if (bytes.size() > 0) {
            sb.append(bytes.toString(StandardCharsets.UTF_8));
        }
        return sb.toString();
    }
}
