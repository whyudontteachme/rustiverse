package app.rustiverse;

import android.app.Application;
import android.content.ComponentCallbacks2;

/**
 * Application Rustiverse. Tugasnya satu: saat sistem menekan memori, lepas
 * WebView keep-alive yang sedang tidak tampil supaya aplikasi tidak dibunuh
 * sistem. Sesi login tetap tersimpan di profil WebView masing-masing.
 */
public class RustiverseApp extends Application {

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            WebViewPool.releaseIdle();
        }
    }
}
