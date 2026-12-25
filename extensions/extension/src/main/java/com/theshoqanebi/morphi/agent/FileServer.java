package com.theshoqanebi.morphi.agent;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Base64;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Answers file requests for this app's own directories. Links are resolved
 * first and the real path has to stay inside the requested root.
 */
final class FileServer {
    private static final int MAX_CHUNK = 256 * 1024;
    private static final int MAX_ENTRIES = 2000;
    private static final int MAX_PATH = 1024;
    private static final int MAX_DEPTH = 256;

    /** Data Explorer recognises this exact text. */
    private static final String CONFLICT =
            "The file was changed by something else since you opened it";

    private static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    private final Map<String, File> roots = new LinkedHashMap<>();
    private final Map<String, String> labels = new LinkedHashMap<>();
    private final boolean writable;
    private final File ownDirectory;

    /** Null inside the app itself, which cannot stop itself and still answer. */
    private final AppStopper stopper;

    FileServer(Context context, boolean writable, File ownDirectory, AppStopper stopper) {
        this.stopper = stopper;
        this.writable = writable;
        this.ownDirectory = ownDirectory;
        addRoot("data", "Private data", context.getDataDir());
        File external = null;
        try {
            external = context.getExternalFilesDir(null);
        } catch (RuntimeException e) {
            // No shared storage on this device or profile.
        }
        if (external != null) addRoot("external", "External app files", external.getParentFile());
        addRoot(
                "device_protected",
                "Device-protected data",
                context.createDeviceProtectedStorageContext().getDataDir());
    }

    private void addRoot(String id, String label, File directory) {
        if (directory == null || roots.containsValue(directory)) return;
        roots.put(id, directory);
        labels.put(id, label);
    }

    JSONArray describeRoots() throws JSONException {
        JSONArray result = new JSONArray();
        for (Map.Entry<String, String> root : labels.entrySet()) {
            result.put(new JSONObject().put("id", root.getKey()).put("label", root.getValue()));
        }
        return result;
    }

    JSONObject answer(JSONObject request) throws JSONException {
        JSONObject result = new JSONObject().put("requestId", request.getString("id"));
        String error;
        try {
            if (request.getString("type").equals("stopApp")) {
                requireWritable();
                stopApp();
                return result.put("done", true);
            }
            File root = roots.get(request.getString("root"));
            if (root == null) throw new Refused("Unknown directory");
            String path = request.optString("path", "");
            switch (request.getString("type")) {
                case "list":
                    return result.put("listing", list(root, path));
                case "read":
                    return result.put("chunk", read(root, path, request));
                case "append":
                    requireWritable();
                    append(root, path, request);
                    return result.put("done", true);
                case "move":
                    requireWritable();
                    move(root, path, request);
                    return result.put("done", true);
                case "createDirectory":
                    requireWritable();
                    Os.mkdir(resolveForChange(root, path).getPath(), 0700);
                    return result.put("done", true);
                case "delete":
                    requireWritable();
                    delete(resolveForChange(root, path), 0);
                    return result.put("done", true);
                default:
                    throw new Refused("This agent does not support that operation");
            }
        } catch (Refused e) {
            error = e.getMessage();
        } catch (ErrnoException e) {
            error =
                    e.errno == OsConstants.ENOENT
                            ? "The item no longer exists"
                            : e.errno == OsConstants.EEXIST
                                    ? "An item with this name exists"
                                    : "Failed: " + Os.strerror(e.errno);
        } catch (IOException | IllegalArgumentException e) {
            error = "Cannot access this item";
        }
        return result.put("error", error);
    }

    private void stopApp() throws Refused {
        if (stopper == null) {
            throw new Refused("Connect without opening the app first");
        }
        try {
            if (stopper.stop()) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new Refused("The app is still running or was started again");
    }

    private void requireWritable() throws Refused {
        if (!writable) throw new Refused("This agent was added as read-only");
    }

    private JSONObject list(File root, String path)
            throws Refused, IOException, ErrnoException, JSONException {
        File directory = resolve(root, path);
        if (!OsConstants.S_ISDIR(Os.stat(directory.getPath()).st_mode)) {
            throw new Refused("This is not a directory");
        }
        String[] names = directory.list();
        if (names == null) throw new Refused("Cannot open this directory");
        JSONArray entries = new JSONArray();
        boolean truncated = false;
        for (String name : names) {
            File item = new File(directory, name);
            if (!isSafeName(name) || isOwn(item)) continue;
            if (entries.length() == MAX_ENTRIES) {
                truncated = true;
                break;
            }
            StructStat stat;
            try {
                stat = Os.lstat(item.getPath());
            } catch (ErrnoException e) {
                continue; // Deleted meanwhile.
            }
            boolean regular = OsConstants.S_ISREG(stat.st_mode);
            entries.put(
                    new JSONObject()
                            .put("name", name)
                            .put(
                                    "type",
                                    regular
                                            ? "file"
                                            : OsConstants.S_ISDIR(stat.st_mode)
                                                    ? "directory"
                                                    : OsConstants.S_ISLNK(stat.st_mode)
                                                            ? "symlink"
                                                            : "other")
                            .put("size", regular ? stat.st_size : 0)
                            .put("modifiedMs", millis(stat)));
        }
        return new JSONObject().put("entries", entries).put("truncated", truncated);
    }

    private JSONObject read(File root, String path, JSONObject request)
            throws Refused, IOException, ErrnoException, JSONException {
        long offset = request.getLong("offset");
        int length = request.getInt("length");
        if (offset < 0 || length < 0 || length > MAX_CHUNK) throw new Refused("Invalid range");
        // Opening a pipe would block for ever, so the type is checked first.
        File file = resolve(root, path);
        requireRegular(Os.stat(file.getPath()));
        FileDescriptor descriptor =
                Os.open(file.getPath(), OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW, 0);
        try {
            StructStat stat = Os.fstat(descriptor);
            requireRegular(stat);
            if (stat.st_size > request.getLong("maxFileBytes")) {
                throw new Refused("The file is larger than the size limit");
            }
            byte[] buffer = new byte[(int) Math.max(0, Math.min(length, stat.st_size - offset))];
            int done = 0;
            while (done < buffer.length) {
                int n = Os.pread(descriptor, buffer, done, buffer.length - done, offset + done);
                if (n <= 0) break;
                done += n;
            }
            return new JSONObject()
                    .put("offset", offset)
                    .put("size", stat.st_size)
                    .put("modifiedMs", millis(stat))
                    .put("data", Base64.encodeToString(buffer, 0, done, Base64.NO_WRAP))
                    .put("eof", offset + done >= stat.st_size);
        } finally {
            Os.close(descriptor);
        }
    }

    private void append(File root, String path, JSONObject request)
            throws Refused, IOException, ErrnoException, JSONException {
        long offset = request.getLong("offset");
        byte[] data = Base64.decode(request.getString("data"), Base64.DEFAULT);
        int flags = OsConstants.O_WRONLY | OsConstants.O_APPEND | OsConstants.O_NOFOLLOW;
        // A new file must not exist yet, so this can never overwrite one.
        if (offset == 0) flags |= OsConstants.O_CREAT | OsConstants.O_EXCL;
        FileDescriptor descriptor =
                Os.open(resolveForChange(root, path).getPath(), flags, 0600);
        try {
            StructStat stat = Os.fstat(descriptor);
            requireRegular(stat);
            if (stat.st_size != offset) throw new Refused("The upload is out of order");
            for (int done = 0; done < data.length; ) {
                done += Os.write(descriptor, data, done, data.length - done);
            }
            Os.fsync(descriptor);
        } finally {
            Os.close(descriptor);
        }
    }

    private void move(File root, String path, JSONObject request)
            throws Refused, IOException, ErrnoException, JSONException {
        File from = resolveForChange(root, path);
        File to = resolveForChange(root, request.getString("destination"));
        StructStat source = Os.lstat(from.getPath());
        StructStat target = null;
        try {
            target = Os.lstat(to.getPath());
        } catch (ErrnoException e) {
            if (e.errno != OsConstants.ENOENT) throw e;
        }
        JSONObject expected = request.optJSONObject("expected");
        if (expected != null
                && (target == null
                        || !OsConstants.S_ISREG(target.st_mode)
                        || target.st_size != expected.getLong("size")
                        || millis(target) != expected.getLong("modifiedMs"))) {
            throw new Refused(CONFLICT);
        }
        if (target != null) {
            if (!request.optBoolean("overwrite")) {
                throw new Refused("An item with this name exists");
            }
            if (!OsConstants.S_ISREG(target.st_mode) || !OsConstants.S_ISREG(source.st_mode)) {
                throw new Refused("Only a file can replace a file");
            }
            // The app may depend on the permissions its own file had.
            Os.chmod(from.getPath(), target.st_mode & 0777);
        }
        Os.rename(from.getPath(), to.getPath());
    }

    private void delete(File item, int depth) throws Refused, ErrnoException {
        if (depth > MAX_DEPTH) throw new Refused("Folders are nested too deeply");
        if (isOwn(item)) throw new Refused("The agent needs this item");
        // lstat: a link is removed, never followed.
        if (OsConstants.S_ISDIR(Os.lstat(item.getPath()).st_mode)) {
            String[] children = item.list();
            if (children != null) {
                for (String child : children) delete(new File(item, child), depth + 1);
            }
        }
        Os.remove(item.getPath());
    }

    private File resolve(File root, String path) throws Refused, IOException {
        checkPath(path);
        File base = root.getCanonicalFile();
        if (path.isEmpty()) return base;
        File real = new File(base, path).getCanonicalFile();
        if (!real.getPath().startsWith(base.getPath() + "/")) {
            throw new Refused("This item is outside the directory");
        }
        if (isOwn(real)) throw new Refused("The agent needs this item");
        return real;
    }

    /** Resolves only the parent, so a change applies to a link itself. */
    private File resolveForChange(File root, String path) throws Refused, IOException {
        checkPath(path);
        if (path.isEmpty()) throw new Refused("The top directory cannot be changed");
        int slash = path.lastIndexOf('/');
        File parent = resolve(root, slash < 0 ? "" : path.substring(0, slash));
        File item = new File(parent, path.substring(slash + 1));
        if (isOwn(item)) throw new Refused("The agent needs this item");
        return item;
    }

    private boolean isOwn(File item) {
        try {
            String own = ownDirectory.getCanonicalPath();
            String path = new File(item.getParentFile().getCanonicalFile(), item.getName()).getPath();
            return path.equals(own) || path.startsWith(own + "/");
        } catch (IOException e) {
            return true;
        }
    }

    private static void checkPath(String path) throws Refused {
        if (path.isEmpty()) return;
        if (path.length() > MAX_PATH) throw new Refused("Path is too long");
        for (String segment : path.split("/", -1)) {
            if (!isSafeName(segment)) throw new Refused("Path contains an unsafe segment");
        }
    }

    private static boolean isSafeName(String name) {
        if (name.isEmpty() || name.length() > 255 || name.equals(".") || name.equals("..")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '/') return false;
        }
        return true;
    }

    private static void requireRegular(StructStat stat) throws Refused {
        if (!OsConstants.S_ISREG(stat.st_mode)) throw new Refused("This is not a regular file");
    }

    private static long millis(StructStat stat) {
        return Math.max(0, stat.st_mtim.tv_sec * 1000 + stat.st_mtim.tv_nsec / 1000000);
    }
}
