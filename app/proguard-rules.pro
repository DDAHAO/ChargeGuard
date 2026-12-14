# ChargeGuard R8 keep 规则（P10-a）。
# 本轮开 R8 只为验证 Release 体积口径与静态检查；原则「不确定就 keep，别赌」。
# 正式发布前若要做逐条收敛，P10-b/后续再评估。

# 1) 数据层序列化路径：DataStore Preferences 的 codec、EventLog、音量恢复日志
-keep class com.chargeguard.data.** { *; }

# DataStore Preferences 依赖的 protobuf-lite 生成类（PreferencesProto 等）
-keep class androidx.datastore.preferences.protobuf.** { *; }
-dontwarn androidx.datastore.preferences.protobuf.**

# 2) 通过字符串 valueOf / name 访问的枚举（AlarmKind 由 AlarmReceiver/GuardService 解析）
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# 3) Application 与四大组件/协调器：名称为字符串访问入口，整体保留
-keep class com.chargeguard.app.** { *; }
-keep class com.chargeguard.service.** { *; }

# 4) 协程内部（自身 consumer rules 已覆盖，这里兜底避免 full mode 误删）
-dontwarn kotlinx.coroutines.**