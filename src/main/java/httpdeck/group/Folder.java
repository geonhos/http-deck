package httpdeck.group;

import httpdeck.parse.HttpFile;

import java.util.List;

/** A folder in the tree: subfolders first, then files, each sorted by name. Path is "" for the root. */
public record Folder(String name, String path, List<Folder> folders, List<HttpFile> files) {
}
