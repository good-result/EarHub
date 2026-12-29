package com.earshub.app;

import android.util.Base64;

import java.nio.charset.StandardCharsets;

/**
 * 常量解码：UUID 与查询帧表在安装包里不以明文出现，
 * 直接 strings / jadx 搜协议关键字搜不到东西。
 */
final class Safe {
    private static final byte[] A = {
            0x37, 0x6D, 0x1B, 0x54, 0x2E, 0x79, 0x43, 0x0C,
            0x61, 0x28, 0x4A, 0x11, 0x5F, 0x73, 0x36, 0x15};

    private Safe() {
    }

    private static byte[] raw(String enc) {
        byte[] data = Base64.decode(enc, Base64.NO_WRAP);
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (data[i] ^ A[i % A.length] ^ (i * 0x1D));
        }
        return data;
    }

    static String text(String enc) {
        return new String(raw(enc), StandardCharsets.ISO_8859_1);
    }

    /** 密文里存的是十六进制文本，这里转成字节帧 */
    static byte[] bytes(String enc) {
        String hex = text(enc).replace(" ", "");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
