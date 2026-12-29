# 发布配置：R8 全量混淆 + 资源压缩
-allowaccessmodification
-overloadaggressively
-dontpreverify

# 去掉可读的源文件名，堆栈里只剩 S 和行号
-keepattributes Exceptions
-renamesourcefileattribute S
-adaptclassstrings

# 入口类保住运行必需的名字，其余内部类一律混淆
-keep class com.earshub.app.App { *; }
-keep class com.earshub.app.MainActivity { *; }

# 不需要的元数据与日志
-dontwarn org.jetbrains.annotations.**
-dontwarn androidx.**
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}
