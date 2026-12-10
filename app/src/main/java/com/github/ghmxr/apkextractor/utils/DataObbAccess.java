package com.github.ghmxr.apkextractor.utils;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.widget.Toast;

import androidx.core.content.PermissionChecker;
import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.ui.ToastManager;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Data/OBB 只使用预期树的实际授权，不以界面提示或目录名后缀代替。 */
public final class DataObbAccess {
    private static final String AUTHORITY = "com.android.externalstorage.documents";
    private static final String PRIMARY = "primary:";
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    private DataObbAccess() { }

    public static boolean usesLegacyStorage(Context context) {
        return Build.VERSION.SDK_INT < Global.USE_DOCUMENT_FILE_SDK_VERSION
                && PermissionChecker.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PermissionChecker.PERMISSION_GRANTED;
    }

    public static String restoreTreeId(boolean data, String packageName) {
        return treeId(data, packageName, Build.VERSION.SDK_INT);
    }

    static String treeId(boolean data, String packageName, int sdk) {
        String root = PRIMARY + (data ? "Android/data" : "Android/obb");
        return sdk >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION && packageName != null
                ? root + "/" + packageName : root;
    }

    private static String displayPath(String treeId) {
        return treeId.substring(PRIMARY.length());
    }

    static boolean matchesTree(String scheme, String authority, List<String> segments, String expected) {
        return "content".equals(scheme) && AUTHORITY.equals(authority) && segments.size() == 2
                && "tree".equals(segments.get(0)) && expected.equals(segments.get(1));
    }

    private static boolean matchesTree(Uri uri, String expected) {
        return uri != null && uri.getQuery() == null && uri.getFragment() == null
                && matchesTree(uri.getScheme(), uri.getAuthority(), uri.getPathSegments(), expected);
    }

    static int modesToPersist(int offered, boolean write) {
        int required = READ | (write ? WRITE : 0);
        return (offered & required) == required ? required : 0;
    }

    private static final class Grant {
        final int problem;
        final Uri uri;

        Grant(int problem, Uri uri) {
            this.problem = problem;
            this.uri = uri;
        }
    }

    /** 界面只显示授权状态，不在 UI 线程访问文档提供方。 */
    public static boolean hasGrant(Context context, String treeId, boolean write) {
        return findGrant(context, treeId, write).uri != null;
    }

    private static Grant findGrant(Context context, String treeId, boolean write) {
        if (Build.VERSION.SDK_INT < 21) return new Grant(R.string.data_obb_tree_unavailable, null);
        boolean found = false;
        try {
            for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
                if (!matchesTree(permission.getUri(), treeId)) continue;
                found = true;
                int modes = (permission.isReadPermission() ? READ : 0) | (permission.isWritePermission() ? WRITE : 0);
                if (modesToPersist(modes, write) != 0) return new Grant(0, permission.getUri());
            }
        } catch (RuntimeException e) {
            return new Grant(R.string.data_obb_tree_unavailable, null);
        }
        return new Grant(found ? R.string.data_obb_grant_incomplete : R.string.data_obb_grant_missing, null);
    }

    /** 非 UI 线程：验证目录可读；恢复额外要求写授权和创建子项能力。 */
    public static DocumentFile requireTree(Context context, String treeId, boolean write) throws IOException {
        Grant grant = findGrant(context, treeId, write);
        int problem = grant.problem;
        if (grant.uri != null && Build.VERSION.SDK_INT >= 21) {
            try {
                Uri root = DocumentsContract.buildDocumentUriUsingTree(grant.uri, treeId);
                try (Cursor cursor = context.getContentResolver().query(root,
                        new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_FLAGS}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()
                            && DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(0))
                            && (!write || (cursor.getInt(1) & DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0)) {
                        DocumentFile document = DocumentFile.fromTreeUri(context, grant.uri);
                        if (document != null) return document;
                    }
                }
            } catch (RuntimeException ignored) {
                // 授权可能在查询期间被撤回；交由调用方停止该操作。
                problem = findGrant(context, treeId, write).problem;
            }
        }
        if (problem == 0) problem = R.string.data_obb_tree_unavailable;
        throw new IOException(displayPath(treeId) + ": " + context.getString(problem));
    }

    /** 选择器的起点仅是提示，不改变系统的目录访问规则。 */
    public static boolean requestTree(Activity activity, int requestCode, String treeId, boolean write) {
        if (Build.VERSION.SDK_INT < 21) {
            showProblem(activity, treeId, R.string.data_obb_tree_unavailable);
            return false;
        }
        Uri tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, treeId);
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        picker.addFlags(READ | (write ? WRITE : 0) | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= 26) {
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUriUsingTree(tree, treeId));
        }
        try {
            activity.startActivityForResult(picker, requestCode);
            ToastManager.showToast(activity, activity.getString(R.string.data_obb_picker_hint, displayPath(treeId)), Toast.LENGTH_LONG);
            return true;
        } catch (RuntimeException e) {
            showProblem(activity, treeId, R.string.data_obb_tree_unavailable);
            return false;
        }
    }

    public static boolean acceptResult(Activity activity, int resultCode, Intent result, String treeId, boolean write) {
        if (resultCode != Activity.RESULT_OK || result == null || result.getData() == null) {
            showProblem(activity, treeId, R.string.data_obb_picker_cancelled);
            return false;
        }
        Uri selected = result.getData();
        if (!matchesTree(selected, treeId)) {
            showProblem(activity, treeId, R.string.data_obb_wrong_tree);
            return false;
        }
        int modes = modesToPersist(result.getFlags(), write);
        if (modes == 0) {
            showProblem(activity, treeId, R.string.data_obb_grant_incomplete);
            return false;
        }
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                activity.getContentResolver().takePersistableUriPermission(selected, modes);
                if (hasGrant(activity, treeId, write)) return true;
            } catch (RuntimeException ignored) {
                // 系统允许选择目录，不一定会发放有效的持久授权。
            }
        }
        showProblem(activity, treeId, R.string.data_obb_grant_not_saved);
        return false;
    }

    private static void showProblem(Activity activity, String treeId, int message) {
        ToastManager.showToast(activity, displayPath(treeId) + ": " + activity.getString(message), Toast.LENGTH_LONG);
    }

    public static void addRestoreTrees(Set<String> trees, ZipFileUtil.ZipFileInfo info,
                                       boolean data, boolean obb) throws IOException {
        addRestoreTrees(trees, info.getEntries(), data, obb, Build.VERSION.SDK_INT);
    }

    static void addRestoreTrees(Set<String> trees, List<ZipRestorePath> entries,
                                boolean data, boolean obb, int sdk) throws IOException {
        boolean hasData = false, hasObb = false;
        Set<String> selected = new LinkedHashSet<>();
        for (ZipRestorePath entry : entries) {
            if (data && entry.getKind() == ZipRestorePath.Kind.DATA) {
                selected.add(treeId(true, entry.getPackageName(), sdk));
                hasData = true;
            } else if (obb && entry.getKind() == ZipRestorePath.Kind.OBB) {
                selected.add(treeId(false, entry.getPackageName(), sdk));
                hasObb = true;
            }
        }
        if ((data && !hasData) || (obb && !hasObb)) throw new IOException("Selected Data/OBB entries could not be verified");
        trees.addAll(selected);
    }
}
