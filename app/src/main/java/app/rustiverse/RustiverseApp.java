package app.rustiverse;

import android.app.Application;
import android.content.ComponentCallbacks2;

/**
 * Application Rustiverse. Tugasnya: menjalankan pemeriksa hemat RAM
 * berkala ({@link MemorySaver}) dan, saat sistem menekan memori,
 * melepas WebView keep-alive yang sedang tidak tampil supaya
 * aplikasi tidak dibunuh sistem. Sesi login tetap tersimpan di
 * profil WebView masing-masing; tab otorisasi belum selesai dan
 * unduhan berjalan tidak dilepas.
 */
public class RustiverseApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        MemorySaver.start(this);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            WebViewPool.releaseIdle();
        }
    }
}
