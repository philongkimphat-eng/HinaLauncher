package com.yuri.onscripter;

import org.libsdl.app.SDLActivity;

public class ONScripter extends SDLActivity {
    // Khớp symbol JNI: Java_com_yuri_onscripter_ONScripter_nativeInitJavaCallbacks
    protected native int nativeInitJavaCallbacks();

    // Engine C++ dùng để mở file qua SAF; trả -1 để onsyuri dùng đường dẫn Linux trực tiếp
    public int getFD(byte[] pathbyte, int mode) {
        return -1;
    }

    // Engine C++ dùng để tạo thư mục qua SAF; trả -1 để onsyuri dùng mkdir thường
    public int mkdir(byte[] pathbyte) {
        return -1;
    }

    // Engine C++ gọi khi phát video
    public void playVideo(byte[] pathbyte) {
    }
}
