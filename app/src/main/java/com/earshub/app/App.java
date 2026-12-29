package com.earshub.app;

import android.app.Application;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;

/**
 * 崩溃捕获：把未捕获异常堆栈写入 files/crash.txt，下次启动时显示在界面日志里。
 * 这样即使没有 adb 也能把崩溃原因反馈出来。
 */
public class App extends Application {

    public static final String CRASH_FILE = "crash.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                File f = new File(getFilesDir(), CRASH_FILE);
                String s = "线程: " + t.getName() + "\n" + Log.getStackTraceString(e);
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(s.getBytes(Charset.forName("UTF-8")));
                }
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** 读取上次崩溃日志，读完即删。 */
    public static String readAndClearCrash(Application app) {
        try {
            File f = new File(app.getFilesDir(), CRASH_FILE);
            if (!f.exists()) return null;
            byte[] buf = new byte[(int) f.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0, r;
                while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            }
            f.delete();
            return new String(buf, Charset.forName("UTF-8"));
        } catch (Throwable t) {
            return null;
        }
    }
}
