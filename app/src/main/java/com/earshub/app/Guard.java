package com.earshub.app;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Debug;

import java.security.MessageDigest;

/** 安装包自检：签名被替换、包被调试时在日志里点出来 */
final class Guard {
    /** 发布证书 SHA-256（全小写无冒号） */
    // 发布证书摘要同样不以明文存放
    private static final String EXPECT = Safe.text("VEIXYm/Y1P/sFA5POjiWnoGzckFSLg6g6MWAKUEPNfD05aeXXn8/BYq/vfuTCTN+cIWIpqtKPw4AaLuNqvkFUg==");

    private Guard() {
    }

    static boolean debugged() {
        try {
            return Debug.isDebuggerConnected() || Debug.waitingForDebugger();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean resignature(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            Signature[] signs = info.signatures;
            if (signs == null || signs.length == 0) return true;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(signs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return !EXPECT.equalsIgnoreCase(sb.toString());
        } catch (Throwable t) {
            return false;
        }
    }
}
