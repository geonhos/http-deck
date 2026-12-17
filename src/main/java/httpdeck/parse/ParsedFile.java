package httpdeck.parse;

import java.util.List;
import java.util.Map;

public record ParsedFile(String relPath, List<RequestDef> requests, Map<String, String> fileVars) {}
