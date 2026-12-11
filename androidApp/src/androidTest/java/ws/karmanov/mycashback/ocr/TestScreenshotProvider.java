package ws.karmanov.mycashback.ocr;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;

import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Serves the assets of the test APK as read-only content URIs ({@code content://<AUTHORITY>/real/<shot>.jpg}),
 * the way a picker hands the app a screenshot. A {@code delayMs} query parameter holds each open for
 * that long, so a test can see the import progress. Declared in the androidTest manifest only.
 *
 * <p>Plain Java on purpose: the provider runs in the test APK's own process, and the test APK
 * leaves out the Kotlin standard library, which it shares with the app under test.
 * {@code screenshotUri} in {@code OcrTestSupport.kt} builds its URIs.
 */
public final class TestScreenshotProvider extends ContentProvider {
    public static final String AUTHORITY = "ws.karmanov.mycashback.test.screenshots";
    public static final String DELAY = "delayMs";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read-only: " + uri);
        String delay = uri.getQueryParameter(DELAY);
        if (delay != null) {
            try {
                Thread.sleep(Long.parseLong(delay));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        String path = uri.getPath();
        if (path == null) throw new FileNotFoundException("no path: " + uri);
        try {
            // The synced screenshots are JPEGs, stored uncompressed in the APK, so they open as descriptors.
            return getContext().getAssets().openFd(path.startsWith("/") ? path.substring(1) : path);
        } catch (IOException e) {
            FileNotFoundException missing = new FileNotFoundException("no asset for " + uri);
            missing.initCause(e);
            throw missing;
        }
    }

    @Override
    public String getType(Uri uri) {
        return "image/jpeg";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
