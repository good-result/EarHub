package com.earshub.app;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.media.AudioManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 耳机中转站。
 * 纯本地 BLE，无账号、无网络请求；仅提供已经实测验证的四个 ANC 预设命令。
 */
public class MainActivity extends Activity {
    private static final String VERSION = "v1.0";
    // 以下 UUID 与查询帧表都不以明文存放，见 Safe
    private static final UUID SERVICE_CTRL = UUID.fromString(Safe.text("B0ARM2rYi6KkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID CHAR_WRITE = UUID.fromString(Safe.text("B0ARM2rYi/akHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID CHAR_NOTIFY = UUID.fromString(Safe.text("B0ARM2rYi/WkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID CCCD = UUID.fromString(Safe.text("B0ARM2jR3fWkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID SPP_UUID = UUID.fromString(Safe.text("BxNHMmiM3vakSwlNMCeUk9KzPBEOIA26vcuALUFfZ/Sk6fKS"));
    // 物奇 7033 透传服务：ceramics-x 这类不开 FE 的机型，官方就是走这条私有通道
    private static final UUID WQ_SVC = UUID.fromString(Safe.text("B0ARM23Y3vSkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ_WRITE = UUID.fromString(Safe.text("B0ARM2vY3fakHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ_NOTIFY = UUID.fromString(Safe.text("B0ARM2vY3fWkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ2_WRITE = UUID.fromString(Safe.text("B0ARM2jY3fakHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ2_NOTIFY = UUID.fromString(Safe.text("B0ARM2jY3fWkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ3_WRITE = UUID.fromString(Safe.text("B0ARMzyO3PGkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final UUID WQ3_NOTIFY = UUID.fromString(Safe.text("B0ARMzyO3PCkHVgeMyeRltewPEtaKA266c2ALkZcafSk5KfB"));
    private static final String PREFS = "starjoy_local";
    private static final String KEY_LAST_DEVICE = "last_device";
    /** 连接上并确认带 roselink FE 控制服务的设备地址，之后自动进「已保存」并参与自动连接 */
    private static final String KEY_VERIFIED = "verified_devices";
    private static final String KEY_ANC_PREFIX = "anc_mode_";
    private static final String KEY_EQ_PREFIX = "eq_mode_";
    private static final String KEY_OPT_PREFIX = "opt_";
    private static final String KEY_BATT_PREFIX = "batt_";
    private static final String KEY_CASE_PREFIX = "case_batt_";
    private static final String KEY_CASE_AT_PREFIX = "case_batt_at_";
    private static final String KEY_CARD_MAT = "look_card_mat";
    private static final String KEY_CARD_RADIUS = "look_card_radius";
    private static final String KEY_CARD_GAP = "look_card_gap";
    private static final String KEY_LID_POPUP = "lid_popup";
    /** 弹窗时机：0 = 开盖就弹，1 = 把耳机拿出来才弹 */
    private static final String KEY_LID_MODE = "lid_popup_mode";
    private static final String[] LID_MODE_NAMES = {"开盖就弹", "取出再弹"};
    private static final String KEY_LID_BG = "lid_bg_path";
    private static final int REQ_LID_BG = 4101;
    private static final String[] LOOK_MAT_NAMES = {"白瓷", "磨砂", "雾灰", "微光"};
    private static final String[] LOOK_RADIUS_NAMES = {"小", "标准", "大"};
    private static final String[] LOOK_GAP_NAMES = {"紧凑", "标准", "宽松"};
    private static final String[] CODEC_NAMES = {"AAC", "LDAC", "LHDC", "LC3"};
    private static final String[] PROMPT_NAMES = {"关", "1", "2", "3", "4", "5"};
    private static final String[] FIND_NAMES = {"左耳", "右耳", "双耳", "停止"};

    // 基于 RoseLink 协议与 LEITEYRE 官方 App 逆向分析恢复的 getInfo 查询（连接后主动问设备全部状态）
    // 实机核对后的 wire 档位：正常/清爽=3、均衡自然=0、增强低频=1、澎湃低频=2
    private static final int[] EQ_WIRE = {3, 0, 1, 2};
    /** 寒武纪官方页顺序：降噪 / 风噪 / 普通 / 通透（TWS 是 降噪 / 正常 / 通透 / 风噪） */
    private static final String[] MODE_NAMES_OVER = {"降噪", "风噪", "普通", "通透"};
    /** CERAMICS-X 官方页顺序：降噪 / 风噪 / 普通 / 通透，对应 0x09 的 wire 1 / 4 / 2 / 3 */
    private static final String[] MODE_NAMES_CERAMICS = {"降噪", "风噪", "普通", "通透"};
    private static final int[] ANC_WIRE_CERAMICS = {1, 4, 2, 3};
    /** 寒武纪音效预设只有三档，wire 与官方一致：HIFI=0 / POP=1 / ROCK=2 */
    private static final String[] EQ_OVER = {"POP", "HIFI", "ROCK"};
    private static final int[] EQ_WIRE_OVER = {1, 0, 2};
    /** 触摸手势动作 0..8，顺序来自 RoseLink setTouchKey（LEITEYRE 官方 App 逆向分析） */
    private static final String[] ACTION_NAMES = {
            "无作用", "播放 / 暂停", "上一曲", "下一曲", "增大音量",
            "降低音量", "游戏模式", "语音助手", "切换降噪"};
    /** 手势序号 1..8 → 简称，用于日志 */
    private static final String[] GESTURE_SHORT = {
            "左耳单击", "左耳双击", "左耳三击", "左耳长按",
            "右耳单击", "右耳双击", "右耳三击", "右耳长按"};
    private static final String[] TAP_NAMES = {"单击", "双击", "三击", "长按"};
    /** 手势在协议里的键：左耳 1..4，右耳 0x11..0x14（实测 0x01 回包结构，不是 1..8 连续） */
    private static final int[] GESTURE_KEY = {1, 2, 3, 4, 0x11, 0x12, 0x13, 0x14};
    private final String[][] eqNames = {{"清爽", "通透"}, {"均衡", "自然"}, {"增强", "低频"}, {"澎湃", "低频"}};

    // 灰白液态玻璃：冷灰渐变底 + 半透明白玻璃卡片 + 石墨实体主按钮
    private static final int BG_TOP = 0xFFF5F7FA;
    private static final int BG_BOTTOM = 0xFFDEE3EB;
    private static final int GLASS_TOP = 0xF0FFFFFF;
    private static final int GLASS_BOTTOM = 0xC4FFFFFF;
    private static final int GLASS_STROKE = 0xAAFFFFFF;
    private static final int INK = 0xFF14161A;
    private static final int SUB = 0xFF7C8189;
    private static final int PRIMARY = 0xFF23262C;
    private static final int GREEN = 0xFF2E8B57;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private final ArrayDeque<byte[]> writeQueue = new ArrayDeque<>();
    private final Object writeLock = new Object();
    private final String[] modeNames = {"降噪", "正常", "通透", "风噪"};

    private final TextView[] modeViews = new TextView[4];
    private final TextView[] batteryText = new TextView[3];
    private final LinearLayout[] batteryItems = new LinearLayout[3];
    private final TextView[] batteryLabels = new TextView[3];
    private final BatteryBar[] batteryBars = new BatteryBar[3];
    /** 当前连接的是头戴（弱水时砂寒武纪）：降噪顺序、音效预设、电量列都不同 */
    private boolean overEar;
    /** CERAMICS-X：TWS，但降噪格位顺序与音效档数跟 StarJoy 不同 */
    private boolean ceramics;
    /** 陶瓷系列属 F8 协议族，外层封装与 rs_common 的 FF 帧不同；-1 表示还没探到 */
    private int f8Encap = -1;
    /** 当前是否走物奇 7033 透传通道（无 FE 的 ceramics-x 走这条） */
    private boolean wqChannel;
    private BluetoothGattCharacteristic wqWrite;
    private BluetoothGattCharacteristic wqNotify;
    /** 这条私有通道上收到的字节数，用来判断某一种封装是否真的换回了数据 */
    private int wqBytes;
    /** 上次读到的有效仓电量（耳机取出后固件会报 0，用它兜住） */
    private int caseCache = -1;
    /** 上一次读到有效仓电量的时间（毫秒） */
    private long caseCacheAt;
    private final boolean[] batteryCharging = new boolean[3];
    private final int[] batteryLastValue = {-1, -1, -1};
    private final long[] batteryLastAt = {0L, 0L, 0L};
    private TextView batteryNote;
    private ImageView heroBlurView;
    private ImageView heroSharpView;
    private TextView heroUnknownView;
    private BluetoothGattCharacteristic notifyChar;
    private volatile int framesReceived;
    private int notifyRetryCount;

    private BluetoothAdapter adapter;
    private BluetoothManager bluetoothManager;
    private final Runnable linkWatch = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            if (!linkWatching) return;
            boolean alive = false;
            try {
                if (sppOnly) {
                    alive = sppConnected || sppConnecting;
                } else if (bluetoothManager != null && target != null) {
                    alive = bluetoothManager.getConnectionState(target, BluetoothProfile.GATT)
                            == BluetoothProfile.STATE_CONNECTED;
                }
            } catch (Throwable ignored) { }
            if (!alive && ready) {
                log("心跳检测到链路已断开（无回调），刷新为未连接");
                handleDisconnected();
                return;
            }
            ui.postDelayed(this, 2000);
        }
    };
    private boolean linkWatching;
    /** 连上后迟迟不就绪的兜底：18 秒还停在“连接中”就重连一次，避免界面一直空等 */
    private final Runnable connectWatch = new Runnable() {
        @Override public void run() {
            if (!gotConnected || ready || userDisconnect || target == null) return;
            if (sppOnly && (sppConnected || sppConnecting)) return;
            log("连上后 18 秒仍未就绪，重新发起连接");
            connectTries = 0;
            if (autoMode) doAutoConnect(); else doConnect();
        }
    };
    /** 服务发现失败/发不出去时的重试次数 */
    private int discoverAttempts;
    /** 这台耳机 BLE 连不上、只开放 SPP 时，控制与状态全部走 SPP */
    private boolean sppOnly;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    /** 头戴耳机的标准 Battery Service 电量特征（0x2A19），TWS 用不到 */
    private BluetoothGattCharacteristic batteryChar;
    private BluetoothDevice target;
    private final Set<String> verified = new HashSet<>();
    /** 用户手动添加过的设备地址，按添加顺序，空就代表主页没有任何设备卡 */
    private final List<String> savedAddrs = new ArrayList<>();
    private static final String KEY_SAVED = "saved_devices";
    private SharedPreferences prefs;


    private TextView deviceNameView;
    private TextView statusView;
    private TextView connectionHintView;
    private TextView mainActionView;
    private TextView errView;
    private TextView logView;
    /** 主页诊断日志卡片，默认收起 */
    private LinearLayout logCardView;
    /** 调试菜单（诊断日志）默认隐藏，主页标题连点五次解锁，仅本次运行有效 */
    private boolean debugUnlocked;
    private int debugTaps;
    private long debugTapAt;
    /** 设置页（诊断日志等收在这里） */
    private LinearLayout settingsPanel;
    /** 外观：卡片材质 0 白瓷 / 1 磨砂 / 2 雾灰 / 3 微光 */
    private int cardMat = 1;
    /** 外观：圆角 0 小 16dp / 1 标准 22dp / 2 大 28dp */
    private int cardRadiusIdx = 1;
    /** 外观：卡片间距 0 紧凑 8dp / 1 标准 12dp / 2 宽松 16dp */
    private int cardGapIdx = 1;
    /** 所有标准卡片，改外观时统一刷背景与间距 */
    private final java.util.List<LinearLayout> allCards = new java.util.ArrayList<>();
    private TextView[] lookMatViews;
    private TextView[] lookRadiusViews;
    private TextView[] lookGapViews;
    /** 个性化设置里的「外观」卡，跟个人化面板一起显隐 */
    private LinearLayout lookCard;
    private TextView headerTitle;
    private boolean settingsFromControls;
    /** 子页右上角的拐弯返回箭头 */
    private ImageView backImg;
    private LinearLayout devicePanel;
    private LinearLayout bondedContainer;
    private LinearLayout controlsCard;
    private ScrollView rootScroll;
    private ImageView gearView;
    private TextView ctrlDeviceName;
    private TextView ctrlStatus;
    /** 耳机回包里的固件版本，如 1.0.8 */
    private TextView ctrlFw;
    /** 设置页显示的当前固件版本 */
    private TextView infoFw;
    private String fwVersion = "";
    private static final String KEY_FW_PREFIX = "fw_";
    private final TextView[] eqViews = new TextView[4];
    private ToggleView gameToggle;
    private ToggleView dualToggle;
    private ToggleView wearToggle;
    private ToggleView touchToggle;
    private final TextView[] codecViews = new TextView[4];
    private final TextView[] promptViews = new TextView[6];
    private final TextView[] findViews = new TextView[4];
    private LinearLayout connectCard;
    private LinearLayout homeScreen;
    private LinearLayout homeGrid;
    private FrameLayout controlsHero;

    // —— 触摸手势：官方 setTouchKey，命令 0x01 + 手势号(1..8) + 动作号(0..8) ——
    /** TWS 出厂默认：左 无作用/播放暂停/上一曲/切换降噪，右 无作用/播放暂停/下一曲/切换降噪 */
    private static final int[] GESTURE_DEFAULT_TWS = {0, 1, 2, 8, 0, 1, 3, 8};
    /** 头戴（寒武纪）官方默认：左耳单击降低音量，右耳单击增大音量，其余（含长按）无作用 */
    private static final int[] GESTURE_DEFAULT_OVER = {5, 0, 0, 0, 4, 0, 0, 0};
    /** 8 项手势动作，直接沿用官方出厂/当前配置，不从耳机读取 */
    private final int[] gestureActions = GESTURE_DEFAULT_TWS.clone();
    /** 用户在 App 里手动改过动作后，换机型重连不再被默认值覆盖 */
    private boolean gestureEdited;
    private LinearLayout gesturePanel;
    private final TextView[] gestureValueViews = new TextView[4];
    /** 头戴（寒武纪）没有长按手势，这一行连分隔线一起收起 */
    private LinearLayout gestureHoldRow;
    private View gestureHoldGap;
    private final TextView[] earSegViews = new TextView[2];
    /** 0 = 左耳，1 = 右耳 */
    private int gestureEar;

    // —— 耳机个性化设置（名称 / MAC）——
    private LinearLayout personalizePanel;
    private TextView infoName;
    private TextView infoMac;

    private int connectTries;
    private boolean autoMode;
    private int seqCounter = 1;
    private int selectedMode;
    /** 编码是否已确认（耳机回包或手机侧 A2DP 读取），未确认时不高亮任何一格 */
    private boolean codecConfirmed;
    private android.bluetooth.BluetoothA2dp a2dp;
    private boolean a2dpRequested;
    // —— SPP（经典蓝牙 RFCOMM）状态读取通道：官方 App 同款 getInfo 查询 ——
    private android.bluetooth.BluetoothSocket sppSocket;
    private java.io.InputStream sppIn;
    private java.io.OutputStream sppOut;
    private final java.io.ByteArrayOutputStream sppBuf = new java.io.ByteArrayOutputStream();
    private final Object sppWriteLock = new Object();
    /** SPP 写入走单线程后台队列，避免 write/flush 阻塞 UI 线程造成点击延迟 */
    private final java.util.concurrent.ExecutorService sppWriter =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "spp-write");
                t.setDaemon(true);
                return t;
            });
    /** 复用中等粗细字体，避免每次刷新分段条都重建 Typeface */
    private final Typeface mediumTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private volatile boolean sppConnected;
    private volatile boolean sppConnecting;
    private int sppSeq = 1;
    private int sppTries;
    /** SPP 侧收到的原始字节总数，用于判断这条通道是否真的通 */
    private int sppBytes;
    /** 是否已收到过任意一条状态回包（0x01 汇总或单条状态） */
    /** 逐条探测表：本机固件对 FA 整包只回 ACK，改成一命令一帧试出哪条能回 */
    private static final byte[][] PROBES = {
            Safe.bytes("cTERMmrR3YS7bFps"),
            Safe.bytes("cTERMmrR"),
            Safe.bytes("cTERMmqr"),
            Safe.bytes("cTERMmip"),
            Safe.bytes("cTERMmiq"),
            Safe.bytes("cTERMmqs"),
            Safe.bytes("cTERMmrf"),
            Safe.bytes("cTERMmrQ"),
            Safe.bytes("cTERMmrZ"),
            Safe.bytes("cTERMmqt"),
            Safe.bytes("cTERMmna"),
            Safe.bytes("cTERMmit"),
    };
    /** 官方 getInfo 的完整字段表：设备只有收到整包才会逐块回状态 */
    private static final int[] GET_INFO_CODES = {
            0x07, 0x08, 0x09, 0x0C, 0x0D, 0x0E, 0x12, 0x2A, 0x2B, 0x2C, 0x2D,
            0x2E, 0x2F, 0x31, 0x32, 0x33, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x3B,
            0x3C, 0x3D, 0x3F, 0x45, 0x46, 0x49,
    };

    private byte[] getInfoPayload() {
        byte[] payload = new byte[GET_INFO_CODES.length + 2];
        payload[0] = (byte) 0xFA;
        payload[1] = 0x01;
        for (int i = 0; i < GET_INFO_CODES.length; i++) {
            payload[i + 2] = (byte) GET_INFO_CODES[i];
        }
        return payload;
    }

    /** 单问电量：FA 01 0C（固件不主动推时的兜底） */
    private static final byte[] BATTERY_QUERY = Safe.bytes("cTERMmqr");
    /** 探测期间哪些命令字真的回了非 ACK 帧 */
    private final java.util.Set<String> probeHits = new java.util.LinkedHashSet<>();
    /** 是否已经从耳机读到真实的降噪档 / 编码 */
    private BroadcastReceiver codecReceiver;

    private volatile boolean ancReported;
    private volatile boolean codecReported;
    /** 是否已收到过真实电量回包（0x0C），用于开盖弹窗只在首次读数时弹一次 */
    private volatile boolean batteryReported;
    /** 本轮开盖连接是否已弹过电量弹窗 */
    private volatile boolean lidPopupShown;
    /** 上一帧双耳是否都还在仓里，用来识别"刚取出"那一瞬间 */
    private volatile boolean lastDockedBoth = true;
    /** 静态持有，供开盖广播判断"App 进程还在不在"，只在 onCreate/onDestroy 里维护 */
    static volatile MainActivity LIVE;
    /** App 是否在前台：前台时用户正看着界面，桌面弹窗就不该再弹 */
    static volatile boolean foreground;
    /** 开盖后正在盯耳机有没有被拿出来 */
    private volatile boolean takeOutWatching;
    private long takeOutWatchEnd;
    /** App 进程活着时动态监听蓝牙连接，做静态 receiver 的兜底，降低"开盖偶尔不弹"的概率 */
    private BroadcastReceiver lidLiveReceiver;
    /** 添加设备页：自动扫描只挑受支持型号 */
    private LinearLayout scanContainer;
    private boolean scanActive;
    private final List<BluetoothDevice> scanFound = new ArrayList<>();
    /** 点击扫描结果发起的配对，配对完成自动添加连接 */
    private String pendingPair;
    private BroadcastReceiver bondReceiver;
    /** 最近一次主动切降噪的时刻（elapsedRealtime），用于短暂忽略过渡态回读 */
    private long ancSwitchAt;
    /** 开盖弹窗开关（个性化设置里可自行开启/关闭），默认关，开启时引导授权悬浮窗 */
    private volatile boolean lidPopupOn = false;
    /** 0 = 开盖就弹，1 = 取出再弹 */
    private static volatile int lidMode = 0;
    private TextView[] lidModeViews;
    private ToggleView lidPopupToggle;
    private TextView lidBgValue;
    /** 本轮探测代号：断开连接时自增，让还没跑完的旧一轮直接作废 */
    private int probeGen;

    private int selectedEq = 1;
    /** 耳机实际支持的编码：StarJoy Ultra 只有 AAC(0) / LDAC(1)，无 LHDC */
    private final java.util.List<Integer> codecWire = new java.util.ArrayList<>();
    private int codecPos;
    private int codecWireValue;
    private LinearLayout codecTrack;
    private int promptIdx = 3;
    private boolean gameOn;
    private boolean dualOn;
    private boolean touchOn = true;
    private boolean wearOn = true;
    private boolean gotConnected;
    private boolean ready;
    private boolean discoveryRequested;
    private boolean userDisconnect;
    private boolean writeInFlight;
    private String lastBattery = "";
    /** 最近一次读到的左右耳真实电量（不看入仓标志），开盖弹窗用它兜底显示数字 */
    private int lastRealL = -1;
    private int lastRealR = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LIVE = this;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        cardMat = prefs.getInt(KEY_CARD_MAT, 1);
        cardRadiusIdx = prefs.getInt(KEY_CARD_RADIUS, 1);
        cardGapIdx = prefs.getInt(KEY_CARD_GAP, 1);
        lidPopupOn = prefs.getBoolean(KEY_LID_POPUP, false);
        lidMode = prefs.getInt(KEY_LID_MODE, 0);
        String realCsv = prefs.getString("batt_real", "");
        String[] realParts = realCsv.split(",");
        if (realParts.length >= 2) {
            try {
                lastRealL = Integer.parseInt(realParts[0]);
                lastRealR = Integer.parseInt(realParts[1]);
            } catch (Throwable ignored) {
            }
        }
        buildUi();
        String crash = App.readAndClearCrash((Application) getApplication());
        if (crash != null) {
            errView.setVisibility(View.VISIBLE);
            errView.setText("上次异常：\n" + crash);
        }
        Set<String> savedVerified = prefs.getStringSet(KEY_VERIFIED, null);
        if (savedVerified != null) verified.addAll(savedVerified);
        String csv = prefs.getString(KEY_SAVED, "");
        for (String part : csv.split(",")) {
            String a = part.trim();
            if (!a.isEmpty() && !savedAddrs.contains(a)) savedAddrs.add(a);
        }

        log("耳机中转站 " + VERSION + " 启动");
        watchLidLive();
        watchBondState();
        String lidTrace = LidDebug.drain(this);
        if (!lidTrace.isEmpty()) log("上次开盖弹窗记录：\n" + lidTrace.trim());
        if (Guard.debugged()) log("注意：当前有调试器附着");
        boolean debuggable = (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!debuggable && Guard.resignature(this)) {
            // 发布包签名被替换，说明这份安装包不是原版，直接停用
            log("安装包签名与发布签名不一致，已停止运行");
            errView.setVisibility(View.VISIBLE);
            errView.setText("安装包签名校验失败：这份安装包被重新打包或二次签名过，已停止运行。请安装原版。");
            ui.postDelayed(this::finish, 4000);
            return;
        }
        if (hasPermissions()) startUp();
        else requestBlePermissions();
    }

    /** 系统返回键：手势页 → 控制页 → 主页；主页才退出 */
    @Override
    public void onBackPressed() {
        if (gesturePanel != null && gesturePanel.getVisibility() == View.VISIBLE) {
            backFromGestures();
            return;
        }
        if (personalizePanel != null && personalizePanel.getVisibility() == View.VISIBLE) {
            backFromPersonalize();
            return;
        }
        if (settingsPanel != null && settingsPanel.getVisibility() == View.VISIBLE) {
            if (settingsFromControls) showControls(); else showHome();
            return;
        }
        if (devicePanel != null && devicePanel.getVisibility() == View.VISIBLE) {
            devicePanel.setVisibility(View.GONE);
            return;
        }
        if (controlsCard != null && controlsCard.getVisibility() == View.VISIBLE) {
            showHome();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
    }

    @Override
    protected void onPause() {
        foreground = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        userDisconnect = true;
        takeOutWatching = false;
        foreground = false;
        if (lidLiveReceiver != null) {
            try {
                unregisterReceiver(lidLiveReceiver);
            } catch (Throwable ignored) {
            }
            lidLiveReceiver = null;
        }
        if (bondReceiver != null) {
            try {
                unregisterReceiver(bondReceiver);
            } catch (Throwable ignored) {
            }
            bondReceiver = null;
        }
        stopDiscoveryScan();
        if (LIVE == this) LIVE = null;
        closeGatt();
        closeSpp();
        super.onDestroy();
    }

    /** 开盖连接就绪后由广播转发进来：用现有连接盯几秒，等耳机被拿出来再弹 */
    boolean startTakeOutWatch(String address) {
        if (!lidPopupOn || lidMode != 1 || target == null || address == null) return false;
        if (!address.equalsIgnoreCase(target.getAddress())) return false;
        if (!LidPopupOverlay.canShow(this)) return false;
        lidPopupShown = false;
        takeOutWatching = true;
        takeOutWatchEnd = SystemClock.elapsedRealtime() + 20000;
        ui.removeCallbacks(takeOutTick);
        ui.postDelayed(takeOutTick, 500);
        log("开始盯耳机取出（20 秒内）");
        return true;
    }

    /** 取出监测：每 1.5 秒问一次电量，靠 0x0C 的在仓标志判断拿没拿出来 */
    private final Runnable takeOutTick = new Runnable() {
        @Override
        public void run() {
            if (!takeOutWatching) return;
            if (SystemClock.elapsedRealtime() > takeOutWatchEnd) {
                takeOutWatching = false;
                log("盯取出结束，耳机一直没拿出来");
                return;
            }
            if (sppConnected && sppOut != null) sendSppFrame(BATTERY_QUERY, "检测取出");
            else sendBleFrame(BATTERY_QUERY, "检测取出");
            ui.postDelayed(this, 1500);
        }
    };

    private void requestBlePermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        ArrayList<String> permissions = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        requestPermissions(permissions.toArray(new String[0]), 1001);
    }

    private boolean hasPermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return false;
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (hasPermissions()) startUp();
        else {
            connectionHintView.setText("请授予附近设备权限后重试");
            log("蓝牙权限未授予");
        }
    }

    private void startUp() {
        adapter = BluetoothAdapter.getDefaultAdapter();
        bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (adapter == null) {
            connectionHintView.setText("这台手机不支持蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            connectionHintView.setText("请先打开手机蓝牙，再点击此处重试");
            mainActionView.setText("重新检测");
            mainActionView.setOnClickListener(v -> startUp());
            return;
        }
        listBonded();
        showHome();
        log("蓝牙就绪，尝试自动连接上次耳机");
        autoConnectLastDevice();
    }

    /** 开盖秒连：启动即用 autoConnect 挂上上次/已配对的 StarJoy，耳机开盖广播时系统直接连，无需点按。 */
    private void autoConnectLastDevice() {
        if (!hasPermissions() || adapter == null || prefs == null) return;
        String last = prefs.getString(KEY_LAST_DEVICE, null);
        BluetoothDevice device = null;
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                if (last != null && d.getAddress().equals(last)) { device = d; break; }
                if (device == null && savedAddrs.contains(d.getAddress())) device = d;
            }
        } catch (Throwable ignored) { }
        if (device != null) {
            beginAutoConnect(device);
        } else {
            log("没有已配对的耳机，等待手动添加");
        }
    }

    private void beginAutoConnect(BluetoothDevice device) {
        if (!hasPermissions()) return;
        target = device;
        fwVersion = "";
        if (infoFw != null) infoFw.setText("未读取");
        if (ctrlFw != null) ctrlFw.setVisibility(View.GONE);
        overEar = isOverEar(nameOf(device));
        ceramics = isCeramics(nameOf(device));
        applyGestureDefaults();
        autoMode = true;
        f8Encap = -1;
        connectTries = 0;
        gotConnected = false;
        ready = false;
        userDisconnect = false;
        seqCounter = 1;
        selectedMode = 0;
        ancReported = false;
        codecReported = false;
        batteryReported = false;
        lidPopupShown = false;
        lastDockedBoth = true;
        framesReceived = 0;
        notifyRetryCount = 0;
        notifyChar = null;
        closeSpp();
        sppTries = 0;
        resetBattery();
        synchronized (writeLock) { writeQueue.clear(); writeInFlight = false; }
        writeChar = null;
        batteryChar = null;
        wqChannel = false;
        wqWrite = null;
        wqNotify = null;
        wqBytes = 0;
        statusView.setText("待连接");
        statusView.setTextColor(SUB);
        connectionHintView.setText("等待耳机开盖，将自动连接");
        loadCachedBattery(device);
        doAutoConnect();
    }

    private void doAutoConnect() {
        if (target == null || userDisconnect) return;
        final BluetoothDevice device = target;
        closeGatt();
        connectTries++;
        gotConnected = false;
        statusView.setText("待连接");
        statusView.setTextColor(SUB);
        connectionHintView.setText("等待耳机开盖（自动连接）");
        log("自动连接 " + nameOf(device) + "（autoConnect，开盖即连）");
        try {
            gatt = device.connectGatt(this, true, gattCallback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                log("系统拒绝创建自动连接，稍后重试");
                ui.postDelayed(this::doAutoConnect, 3000);
                return;
            }
            log("已挂载自动连接，等耳机广播");
        } catch (Throwable t) {
            showError(t);
            ui.postDelayed(this::doAutoConnect, 3000);
        }
    }

    private void openDevicePanel() {
        if (devicePanel.getVisibility() != View.VISIBLE) {
            listBonded();
            devicePanel.setVisibility(View.VISIBLE);
            startDiscoveryScan();
        } else {
            stopDiscoveryScan();
            devicePanel.setVisibility(View.GONE);
        }
    }

    /** 添加页自动扫描：只收带型号指纹的未配对设备，不符合型号的直接忽略 */
    private void startDiscoveryScan() {
        if (adapter == null) return;
        try {
            android.bluetooth.le.BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) {
                log("当前系统不支持低功耗扫描");
                return;
            }
            scanner.stopScan(scanCallback);
            scanFound.clear();
            scanActive = true;
            refreshScanList();
            scanner.startScan(scanCallback);
            log("开始扫描受支持的耳机（15 秒）");
            ui.removeCallbacks(scanStopTask);
            ui.postDelayed(scanStopTask, 15000);
        } catch (Throwable t) {
            scanActive = false;
            refreshScanList();
            log("扫描启动失败：" + t.getClass().getSimpleName());
        }
    }

    private final android.bluetooth.le.ScanCallback scanCallback = new android.bluetooth.le.ScanCallback() {
        @Override
        public void onScanResult(int callbackType, android.bluetooth.le.ScanResult result) {
            try {
                BluetoothDevice d = result == null ? null : result.getDevice();
                if (d == null || d.getAddress() == null) return;
                // 广播里的名字最可靠，device.getName() 还要去读远端，慢而且常拿不到
                String name = nameOf(d);
                try {
                    if (result.getScanRecord() != null && result.getScanRecord().getDeviceName() != null) {
                        name = result.getScanRecord().getDeviceName();
                    }
                } catch (Throwable ignored) {
                }
                // 不符合受支持型号的直接忽略，永远不会出现在添加列表里
                if (!hasModelFingerprint(name)) return;
                if (d.getBondState() == BluetoothDevice.BOND_BONDED) return;
                ui.post(() -> {
                    for (BluetoothDevice e : scanFound) {
                        if (e.getAddress().equals(d.getAddress())) return;
                    }
                    scanFound.add(d);
                    refreshScanList();
                });
            } catch (Throwable ignored) {
            }
        }
    };

    private final Runnable scanStopTask = () -> {
        scanActive = false;
        try {
            if (adapter != null && adapter.getBluetoothLeScanner() != null) {
                adapter.getBluetoothLeScanner().stopScan(scanCallback);
            }
        } catch (Throwable ignored) {
        }
        refreshScanList();
    };

    private void stopDiscoveryScan() {
        scanActive = false;
        ui.removeCallbacks(scanStopTask);
        try {
            if (adapter != null && adapter.getBluetoothLeScanner() != null) {
                adapter.getBluetoothLeScanner().stopScan(scanCallback);
            }
        } catch (Throwable ignored) {
        }
    }

    private void refreshScanList() {
        if (scanContainer == null) return;
        scanContainer.removeAllViews();
        if (scanFound.isEmpty()) {
            TextView none = text(scanActive
                    ? "正在扫描受支持的耳机…（请让耳机开盖、离开手机一定距离）"
                    : "没有扫描到未配对的受支持耳机；开盖再试，或先在系统蓝牙里配对", 12, SUB, false);
            none.setLineSpacing(0, 1.25f);
            none.setPadding(0, dp(4), 0, dp(8));
            scanContainer.addView(none);
            return;
        }
        for (BluetoothDevice d : scanFound) {
            scanContainer.addView(scanDeviceButton(d));
        }
    }

    private TextView scanDeviceButton(BluetoothDevice device) {
        String name = nameOf(device);
        String suffix = device.getAddress();
        if (suffix.length() > 5) suffix = suffix.substring(suffix.length() - 5);
        TextView view = action(name + "  ·  " + suffix + "  配对并添加 ›", false, v -> pairAndAdd(device));
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        view.setTextSize(13);
        view.setTextColor(INK);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(4), 0, 0);
        view.setLayoutParams(lp);
        return view;
    }

    /** 扫描到的未配对设备：先发起系统配对，配对完成自动添加并连接 */
    private void pairAndAdd(BluetoothDevice device) {
        if (device == null) return;
        try {
            pendingPair = device.getAddress();
            log("发起配对：" + nameOf(device));
            boolean started = device.createBond();
            ui.post(() -> connectionHintView.setText(started
                    ? "正在配对 " + nameOf(device) + "…"
                    : "配对未受理，请到系统蓝牙里手动配对这台耳机"));
        } catch (Throwable t) {
            showError(t);
        }
    }

    /** 配对结果广播：配对好且是用户点过的设备，自动添加并连接 */
    private void watchBondState() {
        if (bondReceiver != null) return;
        try {
            bondReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    try {
                        BluetoothDevice d;
                        if (Build.VERSION.SDK_INT >= 33) {
                            d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                        } else {
                            d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        }
                        if (d == null || d.getAddress() == null) return;
                        int state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                        if (state == BluetoothDevice.BOND_BONDED
                                && pendingPair != null && pendingPair.equalsIgnoreCase(d.getAddress())) {
                            pendingPair = null;
                            log("配对完成：" + nameOf(d) + "，自动添加并连接");
                            ui.post(() -> {
                                refreshBondedIfShown();
                                addAndConnect(d);
                            });
                        }
                    } catch (Throwable ignored) {
                    }
                }
            };
            registerReceiver(bondReceiver, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
        } catch (Throwable t) {
            log("配对广播监听失败：" + t.getClass().getSimpleName());
        }
    }

    /** 进入控制页：头图、卡片、返回键与主页的显隐一次到位 */
    private void showControls() {
        if (controlsHero != null) controlsHero.setVisibility(View.VISIBLE);
        if (heroSharpView != null) heroSharpView.setVisibility(View.VISIBLE);
        if (heroBlurView != null) heroBlurView.setVisibility(View.GONE);
        if (heroUnknownView != null) heroUnknownView.setVisibility(View.GONE);
        if (homeScreen != null) homeScreen.setVisibility(View.GONE);
        if (controlsCard != null) controlsCard.setVisibility(View.VISIBLE);
        if (connectCard != null) connectCard.setVisibility(View.GONE);
        if (devicePanel != null) devicePanel.setVisibility(View.GONE);
        if (settingsPanel != null) settingsPanel.setVisibility(View.GONE);
        if (gesturePanel != null) gesturePanel.setVisibility(View.GONE);
        hidePersonalize();
        syncBackButton();
        if (target != null) {
            if (ctrlDeviceName != null) ctrlDeviceName.setText(nameOf(target).replace("LEITEYRE ", ""));
            if (deviceNameView != null) deviceNameView.setText(nameOf(target));
        }
        applyDeviceShape();
    }

    private String[] modeLabels() {
        if (ceramics) return MODE_NAMES_CERAMICS;
        return overEar ? MODE_NAMES_OVER : modeNames;
    }

    /** UI 格位 → 0x09 的 wire 值；只有 CERAMICS-X 的格位顺序和协议不同 */
    private int ancWireOf(int uiIndex) {
        // 寒武纪与陶瓷的界面顺序都是 降噪 / 风噪 / 普通 / 通透，对应 wire 1 / 4 / 2 / 3
        return (ceramics || overEar) ? ANC_WIRE_CERAMICS[uiIndex] : uiIndex + 1;
    }

    /** 0x09 上报的 wire 值 → UI 格位；不认识返回 -1 */
    private int ancIndexOf(int wire) {
        for (int i = 0; i < 4; i++) if (ancWireOf(i) == wire) return i;
        return -1;
    }

    private int[] eqWire() {
        return (overEar || ceramics) ? EQ_WIRE_OVER : EQ_WIRE;
    }

    private String eqName(int i) {
        return (overEar || ceramics) ? EQ_OVER[i] : eqNames[i][0] + eqNames[i][1];
    }

    /** 按设备形态刷新：降噪四格顺序、音效档位与格数、电量列数 */
    private void applyDeviceShape() {
        String[] labels = modeLabels();
        for (int i = 0; i < modeViews.length; i++) {
            if (modeViews[i] != null) modeViews[i].setText(labels[i]);
        }
        for (int i = 0; i < eqViews.length; i++) {
            if (eqViews[i] == null) continue;
            if (overEar || ceramics) {
                if (i < EQ_OVER.length) {
                    eqViews[i].setText(EQ_OVER[i]);
                    eqViews[i].setVisibility(View.VISIBLE);
                } else {
                    eqViews[i].setVisibility(View.GONE);
                }
            } else {
                eqViews[i].setVisibility(View.VISIBLE);
                eqViews[i].setText(eqNames[i][0] + "\n" + eqNames[i][1]);
            }
        }
        for (int i = 0; i < batteryItems.length; i++) {
            LinearLayout item = batteryItems[i];
            if (item == null) continue;
            boolean show = !overEar || i == 0;
            item.setVisibility(show ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) item.getLayoutParams();
            lp.weight = (overEar && i == 0) ? 3 : 1;
            item.setLayoutParams(lp);
            if (batteryLabels[i] != null) {
                batteryLabels[i].setText(overEar ? "电量"
                        : (i == 0 ? "左耳 L" : (i == 1 ? "右耳 R" : "充电仓")));
            }
        }
        String devName = target == null ? "" : nameOf(target);
        int sharp = heroRes(devName);
        int blur = heroBlurRes(devName);
        if (heroSharpView != null) {
            if (sharp != 0) {
                heroSharpView.setImageResource(sharp);
                heroSharpView.setVisibility(View.VISIBLE);
            } else {
                heroSharpView.setVisibility(View.GONE);
            }
        }
        if (heroBlurView != null) {
            if (blur != 0) {
                heroBlurView.setImageResource(blur);
                heroBlurView.setVisibility(View.VISIBLE);
            } else {
                heroBlurView.setVisibility(View.GONE);
            }
        }
        updateModeViews();
        updateEqViews();
    }

    /** 返回按钮只在控制页出现 */
    private void syncBackButton() {
        boolean controls = controlsCard != null && controlsCard.getVisibility() == View.VISIBLE;
        boolean settings = settingsPanel != null && settingsPanel.getVisibility() == View.VISIBLE;
        boolean gestures = gesturePanel != null && gesturePanel.getVisibility() == View.VISIBLE;
        boolean personal = personalizePanel != null && personalizePanel.getVisibility() == View.VISIBLE;
        if (backImg != null) backImg.setVisibility(controls || settings || gestures || personal ? View.VISIBLE : View.GONE);
        if (gearView != null) gearView.setVisibility(controls || settings || gestures || personal ? View.GONE : View.VISIBLE);
        if (headerTitle != null) {
            headerTitle.setText(personal ? "耳机个性化" : (gestures ? "触摸控制" : (settings ? "设置" : "我的设备")));
            headerTitle.setTextSize(personal ? 22 : 26);
        }
    }

    private void openSettings() {
        if (settingsPanel == null) return;
        settingsFromControls = controlsCard != null && controlsCard.getVisibility() == View.VISIBLE;
        settingsPanel.setVisibility(View.VISIBLE);
        if (homeScreen != null) homeScreen.setVisibility(View.GONE);
        if (controlsCard != null) controlsCard.setVisibility(View.GONE);
        if (controlsHero != null) controlsHero.setVisibility(View.GONE);
        if (devicePanel != null) devicePanel.setVisibility(View.GONE);
        if (gesturePanel != null) gesturePanel.setVisibility(View.GONE);
        hidePersonalize();
        if (logCardView != null) logCardView.setVisibility(debugUnlocked ? View.VISIBLE : View.GONE);
        syncBackButton();
        if (infoFw != null) infoFw.setText(fwVersion.isEmpty() ? "未读取" : fwVersion);
        if (logView != null) {
            // 进设置页时把后台记下的开盖弹窗诊断抄进日志，方便当场看卡在哪一步
            String lidTrace = LidDebug.drain(this);
            if (!lidTrace.isEmpty()) logBuf.append("开盖弹窗记录：\n").append(lidTrace.trim()).append('\n');
            logView.setText(logBuf.toString());
        }
        if (rootScroll != null) rootScroll.post(() -> rootScroll.scrollTo(0, 0));
    }

    private void showHome() {
        if (controlsHero != null) controlsHero.setVisibility(View.GONE);
        if (homeScreen != null) homeScreen.setVisibility(View.VISIBLE);
        if (controlsCard != null) controlsCard.setVisibility(View.GONE);
        if (connectCard != null) connectCard.setVisibility(View.GONE);
        if (devicePanel != null) devicePanel.setVisibility(View.GONE);
        if (settingsPanel != null) settingsPanel.setVisibility(View.GONE);
        if (gesturePanel != null) gesturePanel.setVisibility(View.GONE);
        hidePersonalize();
        // 必须等所有面板都隐藏完再刷新标题与右上角，否则会读到上一页的可见状态
        syncBackButton();
        if (homeGrid != null) buildHomeGrid();
    }

    /** 主页双列设备卡片，点击后进入该耳机连接与控制页 */
    private void buildHomeGrid() {
        homeGrid.removeAllViews();
        List<BluetoothDevice> saved = new ArrayList<>();
        Map<String, BluetoothDevice> bonded = new LinkedHashMap<>();
        if (adapter != null) {
            try {
                for (BluetoothDevice d : adapter.getBondedDevices()) bonded.put(d.getAddress(), d);
            } catch (Throwable t) {
                showError(t);
            }
        }
        for (String addr : savedAddrs) {
            BluetoothDevice d = bonded.get(addr);
            if (d == null && adapter != null) {
                try {
                    d = adapter.getRemoteDevice(addr);
                } catch (Throwable ignored) {
                }
            }
            if (d != null && isControllable(d)) saved.add(d);
        }
        if (target != null && savedAddrs.contains(target.getAddress())) {
            boolean exists = false;
            for (BluetoothDevice d : saved) if (d.getAddress().equals(target.getAddress())) exists = true;
            if (!exists) saved.add(0, target);
        }
        TextView hint = text(saved.isEmpty() ? "还没有保存耳机" : "已保存的耳机", 12, SUB, false);
        hint.setPadding(dp(2), dp(2), 0, dp(10));
        homeGrid.addView(hint);
        if (saved.isEmpty()) {
            TextView empty = text("点击下方“添加设备”，扫描并连接你的耳机。", 14, SUB, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(18), dp(38), dp(18), dp(38));
            homeGrid.addView(empty, matchWrap());
            return;
        }
        for (int i = 0; i < saved.size(); i++) {
            View cardView = homeDeviceCard(saved.get(i));
            LinearLayout.LayoutParams lp = matchWrap();
            lp.setMargins(0, i == 0 ? 0 : dp(12), 0, 0);
            homeGrid.addView(cardView, lp);
        }
    }

    private View homeDeviceCard(BluetoothDevice device) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dp(18), dp(18), dp(18), dp(18));
        applyCardStyle(item);
        item.setElevation(dp(2));
        item.setOnClickListener(v -> beginConnect(device));
        attachSwipeDelete(item, device);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        String name = nameOf(device);
        String lowerName = name.toLowerCase();
        if (lowerName.contains("starjoy") || lowerName.contains("star joy")) {
            name = "StarJoy Ultra";
        } else if (lowerName.contains("cambrian")) {
            name = "Cambrian";
        } else if (name.length() > 22) {
            name = name.substring(0, 22) + "…";
        }
        TextView title = text(name, 17, INK, true);
        title.setMaxLines(1);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean connected = target != null && target.getAddress().equals(device.getAddress()) && ready;
        TextView actionText = text(connected ? "已连接" : "点击连接  ›", 12, connected ? GREEN : SUB, false);
        actionText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        top.addView(actionText);
        item.addView(top, matchWrap());

        int heroId = heroRes(nameOf(device));
        if (heroId != 0) {
            ImageView image = new ImageView(this);
            image.setImageResource(heroId);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(174));
            imgLp.setMargins(0, dp(6), 0, 0);
            item.addView(image, imgLp);
        } else {
            // 没有这款的实拍图：只留标题行，避免用别款产品图冒充
            item.setPadding(dp(18), dp(16), dp(18), dp(16));
        }
        return item;
    }

    /** 只保留真正可控制的机型，避免误选其它品牌耳机后“连上却无面板” */
    private void toggleDevicePanel() {
        if (devicePanel.getVisibility() == View.VISIBLE) {
            stopDiscoveryScan();
            devicePanel.setVisibility(View.GONE);
        } else {
            listBonded();
            devicePanel.setVisibility(View.VISIBLE);
            startDiscoveryScan();
        }
    }

    private void listBonded() {
        if (adapter == null || bondedContainer == null) return;
        bondedContainer.removeAllViews();
        try {
            List<BluetoothDevice> devices = new ArrayList<>();
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                if (isControllable(d)) devices.add(d);
            }
            TextView tip = text(devices.isEmpty()
                    ? "还没有已配对的受支持设备\n开盖扫描上方列表，或在系统蓝牙里配对后回来"
                    : "受支持的已配对设备（点一下即添加并连接）", 12, SUB, false);
            tip.setLineSpacing(0, 1.25f);
            tip.setPadding(0, dp(4), 0, dp(8));
            bondedContainer.addView(tip);
            // 不符合型号的已配对设备不再出现在这里，无法添加
            for (BluetoothDevice d : devices) bondedContainer.addView(deviceButton(d, false));
        } catch (Throwable t) {
            showError(t);
        }
    }

    private TextView deviceButton(BluetoothDevice device, boolean candidate) {
        String name = nameOf(device);
        String suffix = device.getAddress();
        if (suffix.length() > 5) suffix = suffix.substring(suffix.length() - 5);
        String label = (savedAddrs.contains(device.getAddress()) ? "★  " : "")
                + name + "  ·  " + suffix + (candidate ? "  验证 ›" : "");
        TextView view = action(label, false, v -> addAndConnect(device));
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        view.setTextSize(13);
        view.setTextColor(candidate ? SUB : INK);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(4), 0, 0);
        view.setLayoutParams(lp);
        return view;
    }

    private boolean isSupportedHeadset(String name) {
        String n = name.toLowerCase();
        return n.contains("starjoy") || n.contains("star joy") || n.contains("cambrian");
    }

    /**
     * 型号指纹：这两款在广播名里带固定的型号段（StarJoy / CAMBRIAN），
     * 这是蓝牙侧能稳定读到的型号标识；MAC 不参与判断，所以同一型号任意一台都能用。
     */
    private static final String[] MODEL_FINGERPRINTS = {"starjoy", "star joy", "cambrian", "ceramics", "ceramic-x"};

    private boolean hasModelFingerprint(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase();
        for (String f : MODEL_FINGERPRINTS) if (n.contains(f)) return true;
        return false;
    }

    /** 只能添加带型号指纹的设备；连上验过 FE 控制服务的老设备也放行 */
    private boolean isControllable(BluetoothDevice d) {
        if (d == null) return false;
        return hasModelFingerprint(nameOf(d)) || verified.contains(d.getAddress());
    }

    /** 添加设备：先连上验指纹（FE 控制服务），验过才写进已保存列表 */
    private void addAndConnect(BluetoothDevice device) {
        if (device == null) return;
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
            log("这台还没配对，发起系统配对：" + nameOf(device));
            pairAndAdd(device);
            return;
        }
        if (!isControllable(device)) {
            log("拒收：" + nameOf(device) + "（名字里没有型号指纹，也没有验证记录）");
            ui.post(() -> connectionHintView.setText("这台不是受支持的型号，无法添加"));
            return;
        }
        beginConnect(device);
    }

    private void rememberDevice(BluetoothDevice device) {
        if (device == null || device.getAddress() == null) return;
        if (savedAddrs.contains(device.getAddress())) return;
        savedAddrs.add(device.getAddress());
        prefs.edit().putString(KEY_SAVED, joinAddrs()).apply();
        log("已添加设备：" + nameOf(device));
        ui.post(this::refreshBondedIfShown);
    }

    /** 只有通过型号/协议验证的设备才进入可信表和主页，不按 MAC 限制同型号的其他设备。 */
    private void registerControllable(BluetoothDevice device, String evidence) {
        if (device == null || device.getAddress() == null) return;
        if (verified.add(device.getAddress())) {
            prefs.edit().putStringSet(KEY_VERIFIED, new HashSet<>(verified)).apply();
            log("验证通过，已登记为可控设备：" + nameOf(device) + "（" + evidence + "）");
        }
        rememberDevice(device);
    }

    /** 主页设备卡：左右滑动超过阈值触发删除，未滑够自动回弹，不误触点击。 */
    private void attachSwipeDelete(final View item, final BluetoothDevice device) {
        final float[] startX = {0f};
        final float[] startY = {0f};
        final boolean[] dragging = {false};
        item.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX[0] = ev.getRawX();
                    startY[0] = ev.getRawY();
                    dragging[0] = false;
                    v.animate().cancel();
                    v.setTranslationX(0f);
                    v.setAlpha(1f);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - startX[0];
                    float dy = ev.getRawY() - startY[0];
                    if (!dragging[0] && Math.abs(dx) > dp(14) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        dragging[0] = true;
                    }
                    if (dragging[0]) {
                        float limit = v.getWidth() * 0.75f;
                        float clamped = Math.max(-limit, Math.min(limit, dx));
                        v.setTranslationX(clamped);
                        float f = Math.min(1f, Math.abs(clamped) / (v.getWidth() * 0.5f));
                        v.setAlpha(1f - 0.35f * f);
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (dragging[0]) {
                        float dx = ev.getRawX() - startX[0];
                        float threshold = v.getWidth() * 0.35f;
                        if (Math.abs(dx) > threshold) {
                            float dir = dx > 0 ? 1f : -1f;
                            v.animate().translationX(dir * v.getWidth()).alpha(0f).setDuration(180)
                                    .withEndAction(() -> confirmDelete(device, v)).start();
                        } else {
                            v.animate().translationX(0f).alpha(1f).setDuration(160).start();
                        }
                        return true;
                    }
                    return false;
                }
            }
            return false;
        });
    }

    /** 滑动到位后弹出删除确认；取消回弹，确认后从已保存列表移除（不解除系统配对）。 */
    private void confirmDelete(BluetoothDevice device, View card) {
        card.setTranslationX(0f);
        card.setAlpha(1f);
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, dp(10), 0, dp(10));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glass(0xFFFFFFFF, 0xFFF7F8FA, 0x66FFFFFF, 26));
        box.setElevation(dp(12));

        TextView title = text("删除设备", 17, INK, true);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams titleLp = matchWrap();
        titleLp.setMargins(dp(22), dp(22), dp(22), 0);
        box.addView(title, titleLp);

        TextView body = text("把「" + nameOf(device) + "」从已保存设备中移除？",
                14, 0xFF5A5F67, false);
        body.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams bodyLp = matchWrap();
        bodyLp.setMargins(dp(22), dp(10), dp(22), 0);
        box.addView(body, bodyLp);

        TextView tip = text("不会解除系统蓝牙配对", 12, 0xFF9AA0A8, false);
        LinearLayout.LayoutParams tipLp = matchWrap();
        tipLp.setMargins(dp(22), dp(6), dp(22), dp(6));
        box.addView(tip, tipLp);

        View line = new View(this);
        line.setBackgroundColor(0xFFF1F3F7);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lineLp.setMargins(dp(22), dp(16), dp(22), 0);
        box.addView(line, lineLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = text("取消", 15, 0xFF5A5F67, false);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(16), 0, dp(18));
        cancel.setOnClickListener(v -> dialog.dismiss());
        TextView confirm = text("删除", 15, INK, true);
        confirm.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        confirm.setGravity(Gravity.CENTER);
        confirm.setPadding(0, dp(16), 0, dp(18));
        confirm.setOnClickListener(v -> {
            dialog.dismiss();
            forgetDevice(device.getAddress());
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        actions.addView(confirm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(actions, matchWrap());

        outer.addView(box, matchWrap());
        dialog.setContentView(outer);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            window.setDimAmount(0.32f);
        }
        dialog.show();
        Window shown = dialog.getWindow();
        if (shown != null) {
            int screen = getResources().getDisplayMetrics().widthPixels;
            shown.setLayout(Math.max(dp(280), screen - dp(32) * 2),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void forgetDevice(String address) {
        if (address == null) return;
        boolean removed = savedAddrs.remove(address);
        verified.remove(address);
        prefs.edit().putString(KEY_SAVED, joinAddrs())
                .putStringSet(KEY_VERIFIED, new HashSet<>(verified)).apply();
        if (removed) log("已移除设备：" + address);
        ui.post(this::refreshBondedIfShown);
    }

    /**
     * 兜底验证：名字里没有型号指纹的设备，GATT 里又没有 FE 控制服务时，
     * 再用 roselink 的 SPP UUID 试连一次：连得上说明是同一体系（只是本 App 不支持控制），
     * 连不上说明根本不是 roselink 设备。
     */
    private void probeSppUuid(final BluetoothDevice device) {
        if (device == null) return;
        new Thread(() -> {
            android.bluetooth.BluetoothSocket s = null;
            boolean ok = false;
            try {
                s = device.createRfcommSocketToServiceRecord(SPP_UUID);
                s.connect();
                ok = true;
            } catch (Throwable t) {
                log("SPP 验连失败：" + t.getClass().getSimpleName());
            } finally {
                try { if (s != null) s.close(); } catch (Throwable ignored) { }
            }
            final boolean hit = ok;
            if (hit) {
                log("SPP UUID 可连：" + nameOf(device) + " 属 roselink 体系，但无 FE 控制服务，本 App 不支持控制，未添加");
                ui.post(() -> {
                    if (connectionHintView != null) {
                        connectionHintView.setText("这台属于 roselink 体系，但没有 FE 控制服务\n当前只支持 StarJoy Ultra / Cambrian，未添加");
                    }
                });
            } else {
                log("SPP UUID 也连不上：" + nameOf(device) + " 不是 roselink 设备，未添加");
                ui.post(() -> {
                    if (connectionHintView != null) {
                        connectionHintView.setText("不是 roselink 体系设备，未添加");
                    }
                });
            }
        }, "spp-probe").start();
    }

    /** 官方 App 里出现过的私有控制服务：没有 FE 时要看它是不是挂了这些 */
    private static final String[] CAND_SVC = {
            "00001001-0000-1000-8000-00805f9b34fb",
            "00001002-0000-1000-8000-00805f9b34fb",
            "00002001-0000-1000-8000-00805f9b34fb",
            "00002002-0000-1000-8000-00805f9b34fb",
            "0000ff16-0000-1000-8000-00805f9b34fb",
            "0000ff17-0000-1000-8000-00805f9b34fb",
            "0cf12d31-fac3-4553-bd80-d6832e7b3931",
            "0cf12d32-fac3-4553-bd80-d6832e7b3931",
            "7d8bee7c-b17c-49bc-aa48-9a7b76098f20",
    };

    /** 把整张 GATT 表打进日志：没有 FE 的机型要先确认它到底挂了哪条控制通道 */
    private void dumpGatt(BluetoothGatt g) {
        StringBuilder all = new StringBuilder("GATT 服务表：");
        for (BluetoothGattService s : g.getServices()) {
            all.append('[').append(s.getUuid()).append(']');
        }
        log(all.toString());
        for (BluetoothGattService s : g.getServices()) {
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                String cu = c.getUuid().toString().toLowerCase(java.util.Locale.US);
                String flag = "";
                for (String cand : CAND_SVC) {
                    if (cand.equals(cu)) {
                        flag = " ★候选控制特征";
                        break;
                    }
                }
                log("  特征 " + cu + " 属性=0x" + Integer.toHexString(c.getProperties()) + flag);
            }
        }
    }

    /**
     * 物奇 7033/7034 透传服务：官方 App 对这类不开 FE 的机型就是在这条私有特征对上收发。
     * 订阅通知特征，之后命令全部写进写特征。
     */
    private boolean bindWq(BluetoothGatt g) {
        BluetoothGattService svc = g.getService(WQ_SVC);
        if (svc == null) {
            svc = g.getService(UUID.fromString("00007034-0000-1000-8000-00805f9b34fb"));
        }
        if (svc == null) return false;
        BluetoothGattCharacteristic w = svc.getCharacteristic(WQ_WRITE);
        BluetoothGattCharacteristic n = svc.getCharacteristic(WQ_NOTIFY);
        if (w == null || n == null) {
            w = svc.getCharacteristic(WQ2_WRITE);
            n = svc.getCharacteristic(WQ2_NOTIFY);
        }
        if (w == null || n == null) {
            w = svc.getCharacteristic(WQ3_WRITE);
            n = svc.getCharacteristic(WQ3_NOTIFY);
        }
        if (w == null || n == null) {
            log("有 " + svc.getUuid() + " 服务，但没有成对的写/通知特征");
            return false;
        }
        wqWrite = w;
        wqNotify = n;
        wqChannel = true;
        log("绑定物奇透传通道：写 " + w.getUuid() + "，通知 " + n.getUuid());
        try {
            g.setCharacteristicNotification(n, true);
            BluetoothGattDescriptor d = n.getDescriptor(CCCD);
            if (d != null) {
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                if (!g.writeDescriptor(d)) markReady(g);
            } else {
                markReady(g);
            }
        } catch (Throwable t) {
            showError(t);
            return false;
        }
        // 私有通道上常有厂商塞的可读特征，电量偶尔就藏在这里：先全读一遍留证
        for (BluetoothGattService s2 : g.getServices()) {
            for (BluetoothGattCharacteristic c2 : s2.getCharacteristics()) {
                if ((c2.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                    try { g.readCharacteristic(c2); } catch (Throwable ignored) { }
                }
            }
        }
        ui.postDelayed(() -> markReady(g), 1500);
        return true;
    }

    private void closeQuietly(BluetoothGatt g) {
        try {
            if (g != null) {
                g.disconnect();
                g.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private String joinAddrs() {
        StringBuilder sb = new StringBuilder();
        for (String a : savedAddrs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(a);
        }
        return sb.toString();
    }

    private void refreshBondedIfShown() {
        if (homeGrid != null && homeGrid.getParent() != null) buildHomeGrid();
        if (bondedContainer != null) listBonded();
    }

    private boolean isOverEar(String name) {
        return name != null && name.toLowerCase().contains("cambrian");
    }

    private boolean isCeramics(String name) {
        if (name == null) return false;
        String n = name.toLowerCase();
        return n.contains("ceramics") || n.contains("ceramic-x");
    }

    /** 每款耳机只用自己的产品图，没有图的机型返回 0，绝不拿别款的图顶上 */
    private int heroRes(String name) {
        if (name == null) return 0;
        String n = name.toLowerCase();
        if (n.contains("cambrian")) return R.drawable.hero_cambrian;
        if (n.contains("ceramics") || n.contains("ceramic-x")) return R.drawable.hero_ceramics;
        if (n.contains("starjoy") || n.contains("star joy")) return R.drawable.hero_case;
        return 0;
    }

    private int heroBlurRes(String name) {
        if (name == null) return 0;
        String n = name.toLowerCase();
        if (n.contains("cambrian")) return R.drawable.hero_cambrian;
        if (n.contains("ceramics") || n.contains("ceramic-x")) return R.drawable.hero_ceramics;
        if (n.contains("starjoy") || n.contains("star joy")) return R.drawable.hero_case_blur;
        return 0;
    }


    private void beginConnect(BluetoothDevice device) {
        if (!hasPermissions()) {
            requestBlePermissions();
            return;
        }
        // 已经连着同一副耳机：只切视图，绝不重连（重连会把当前档位清成未知）
        if (target != null && gatt != null && device.getAddress().equals(target.getAddress())
                && (ready || gotConnected)) {
            autoMode = false;
            showControls();
            if (ready) {
                connectionHintView.setText("本地 BLE 已连接");
                log("已在连接中，直接进入控制页");
            } else {
                connectionHintView.setText("正在建立连接…");
            }
            return;
        }
        target = device;
        // StarJoy 是基准机型：每次连接都按当前设备名完整重判两个机型标志，
        // 不残留上一台的判定（否则先连陶瓷/寒武纪再连 StarJoy，音效和档位会串）
        overEar = isOverEar(nameOf(device));
        ceramics = isCeramics(nameOf(device));
        applyGestureDefaults();
        autoMode = false;
        sppOnly = false;
        gotConnected = false;
        ready = false;
        userDisconnect = false;
        seqCounter = 1;
        selectedMode = 0;
        batteryReported = false;
        lidPopupShown = false;
        lastDockedBoth = true;
        framesReceived = 0;
        notifyRetryCount = 0;
        notifyChar = null;
        closeSpp();
        sppTries = 0;
        resetBattery();
        synchronized (writeLock) {
            writeQueue.clear();
            writeInFlight = false;
        }
        writeChar = null;
        batteryChar = null;
        wqChannel = false;
        wqWrite = null;
        wqNotify = null;
        wqBytes = 0;
        showControls();
        connectionHintView.setText("正在建立连接…");
        resetBattery();
        loadCachedBattery(device);
        doConnect();
    }

    private void doConnect() {
        if (target == null || userDisconnect) return;
        final BluetoothDevice device = target;
        closeGatt();
        connectTries++;
        gotConnected = false;
        discoveryRequested = false;
        statusView.setText("连接中");
        statusView.setTextColor(PRIMARY);
        connectionHintView.setText("第 " + connectTries + " 次连接，请稍候");
        log("连接 " + nameOf(device) + "（第 " + connectTries + " 次）"
                + " 类型=" + deviceTypeName(device) + " 配对=" + bondName(device));
        // 先释放上一条连接，留出间隔再发起，避免蓝牙栈返回 133
        ui.postDelayed(() -> openGatt(device), connectTries == 1 ? 120 : 600);
    }

    private void openGatt(final BluetoothDevice device) {
        if (device != target || userDisconnect) return;
        try {
            gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                log("系统拒绝创建连接，稍后重试");
                ui.postDelayed(this::retryConnect, 800);
                return;
            }
            final BluetoothGatt current = gatt;
            log("已发起 GATT 连接");
            ui.postDelayed(() -> {
                if (gatt == current && !gotConnected && !userDisconnect) {
                    log("20 秒无 BLE 回调，改走 SPP 直连（若官方 App 正连着这台耳机，"
                            + "请先在官方 App 断开，同一副耳机不给两边同时连接）");
                    refreshCache(current);
                    closeGatt();
                    sppOnly = true;
                    connectSpp(device);
                    retryConnect();
                }
            }, 20000);
        } catch (Throwable t) {
            showError(t);
            retryConnect();
        }
    }

    /** 断开后的统一处理：停心跳、清状态、回主页、电量显示横线 */
    private void handleDisconnected() {
        probeGen++;
        linkWatching = false;
        ui.removeCallbacks(linkWatch);
        ui.removeCallbacks(connectWatch);
        gotConnected = false;
        ready = false;
        closeSpp();
        ui.post(() -> {
            resetBattery();
            if (ctrlStatus != null) {
                ctrlStatus.setText("未连接");
                paintStatus(ctrlStatus, false);
            }
            if (ctrlFw != null) ctrlFw.setVisibility(View.GONE);
            controlsCard.setVisibility(View.GONE);
            syncBackButton();
            showHome();
            statusView.setText("未连接");
            statusView.setTextColor(SUB);
            connectionHintView.setText(userDisconnect ? "已断开" : "连接中断，正在尝试恢复");
        });
        closeGatt();
        if (!userDisconnect) retryConnect();
    }

    private void retryConnect() {
        if (userDisconnect || target == null || gotConnected) return;
        if (autoMode) {
            // 自动模式下断开就重新挂载 autoConnect，等下一次开盖
            ui.postDelayed(this::doAutoConnect, 1200);
            return;
        }
        if (connectTries < 5) {
            ui.postDelayed(this::doConnect, 800);
        } else {
            if (heroSharpView != null) heroSharpView.setVisibility(View.GONE);
            if (heroBlurView != null) heroBlurView.setVisibility(View.VISIBLE);
            if (heroUnknownView != null) heroUnknownView.setVisibility(View.VISIBLE);
            statusView.setText("未连接");
            statusView.setTextColor(SUB);
            connectionHintView.setText("未连上，已转为等待耳机开盖，开盖将自动连接");
            mainActionView.setText("立即重试");
            mainActionView.setOnClickListener(v -> beginConnect(target));
            log("手动连接耗尽，回退到开盖自动连接");
            autoMode = true;
            ui.postDelayed(this::doAutoConnect, 1500);
        }
    }

    private void refreshCache(BluetoothGatt current) {
        try {
            Method method = current.getClass().getMethod("refresh");
            method.invoke(current);
        } catch (Throwable ignored) {
        }
    }

    private void discoverServices(BluetoothGatt current) {
        if (current != gatt || discoveryRequested || ready) return;
        discoveryRequested = true;
        try {
            if (!current.discoverServices()) {
                discoveryRequested = false;
                retryDiscover(current);
            }
        } catch (Throwable t) {
            discoveryRequested = false;
            log("服务发现失败：" + t.getMessage());
            retryDiscover(current);
        }
    }

    /** 服务发现没发出去（或系统回了失败）时补几次，别让界面一直停在“连接中” */
    private void retryDiscover(BluetoothGatt current) {
        if (current != gatt || ready) return;
        if (discoverAttempts >= 4) return;
        discoverAttempts++;
        ui.postDelayed(() -> discoverServices(current), 500);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (g != gatt) {
                try { g.close(); } catch (Throwable ignored) { }
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gotConnected = true;
                discoverAttempts = 0;
                log("BLE 已连接，读取控制服务");
                ui.post(() -> {
                    // 不再只藏主页（那样会露出一片空白），直接进控制页看“连接中”
                    if (homeScreen != null && homeScreen.getVisibility() == View.VISIBLE
                            || controlsCard != null && controlsCard.getVisibility() == View.VISIBLE
                            || controlsCard == null) {
                        showControls();
                    }
                    statusView.setText("连接中");
                    statusView.setTextColor(PRIMARY);
                });
                try { g.requestMtu(247); } catch (Throwable ignored) { }
                ui.postDelayed(() -> discoverServices(g), 120);
                ui.removeCallbacks(connectWatch);
                ui.postDelayed(connectWatch, 18000);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                log("连接已断开，status=" + status);
                if (status == 133) refreshCache(g);
                handleDisconnected();
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            discoverServices(g);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("服务发现失败，status=" + status);
                discoveryRequested = false;
                retryDiscover(g);
                return;
            }
            discoverAttempts = 0;
            BluetoothGattService service = g.getService(SERVICE_CTRL);
            if (service == null) {
                BluetoothDevice only = g.getDevice();
                String rname = only == null ? "这台设备" : nameOf(only);
                log("未找到控制服务 FE：" + rname);
                dumpGatt(g);
                // 关掉 FE 的机型（ceramics-x）在 GATT 上留了一条物奇透传服务，先走它
                if (bindWq(g)) return;
                // 连 0703 都没有，再退回 SPP 直连
                log("这台既没有 FE 也没有 0703 通道，改为 SPP 直连控制");
                sppOnly = true;
                ui.post(() -> {
                    if (connectionHintView != null) {
                        connectionHintView.setText(rname + " 走 SPP 通道连接中…");
                    }
                });
                if (only != null) {
                    ui.post(() -> connectSpp(only));
                    // 8 秒内一条协议帧都没有，才判定不是 roselink 设备
                    ui.postDelayed(() -> {
                        if (ready || userDisconnect) return;
                        if (target == null || !target.getAddress().equals(only.getAddress())) return;
                        // 已知型号不判死：陶瓷系列第一条回包要等 F8 封装探测完
                        if (ceramics) {
                            log("已知型号，SPP 通道继续等回包，不做判死");
                            return;
                        }
                        log("SPP 已连但没收到 roselink 协议回包，判定这台不支持控制");
                        sppOnly = false;
                        closeSpp();
                        ui.post(() -> connectionHintView.setText(
                                "这台耳机没有可用的控制通道，未添加"));
                    }, 8000);
                }
                return;
            }
            writeChar = service.getCharacteristic(CHAR_WRITE);
            notifyChar = service.getCharacteristic(CHAR_NOTIFY);
            if (writeChar == null || notifyChar == null) {
                log("控制特征不完整，改走 SPP 直连");
                sppOnly = true;
                final BluetoothDevice onlyDev = g.getDevice();
                if (onlyDev != null) ui.post(() -> connectSpp(onlyDev));
                return;
            }
            BluetoothDevice connected = g.getDevice();
            if (connected != null) {
                if (hasModelFingerprint(nameOf(connected)) || verified.contains(connected.getAddress())) {
                    registerControllable(connected, "型号指纹 + FE 控制服务");
                } else {
                    // 改名设备不能只凭“有 FE 服务”就加入，必须再收到一帧有效协议回包。
                    log("发现 FE 控制服务，等待有效协议回包后再添加：" + nameOf(connected));
                }
            }
            if (overEar) {
                StringBuilder svc = new StringBuilder("寒武纪 GATT 服务：");
                for (BluetoothGattService s : g.getServices()) svc.append(s.getUuid()).append(' ');
                log(svc.toString());
                // 没有标准 0x180F，说明电量藏在私有特征里：把所有可读特征逐个读一遍，值打进日志
                for (BluetoothGattService s : g.getServices()) {
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        log("特征 " + c.getUuid() + " 属性=0x"
                                + Integer.toHexString(c.getProperties()));
                        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                            try { g.readCharacteristic(c); } catch (Throwable ignored) { }
                        }
                    }
                }
                BluetoothGattService batt = g.getService(java.util.UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"));
                if (batt != null) {
                    BluetoothGattCharacteristic level = batt.getCharacteristic(java.util.UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb"));
                    if (level != null) {
                        batteryChar = level;
                        log("找到标准电量服务，读取电池等级");
                        try {
                            g.setCharacteristicNotification(level, true);
                            BluetoothGattDescriptor bd = level.getDescriptor(CCCD);
                            if (bd != null) {
                                bd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                                g.writeDescriptor(bd);
                            }
                        } catch (Throwable ignored) { }
                        g.readCharacteristic(level);
                    }
                }
            }
            try {
                g.setCharacteristicNotification(notifyChar, true);
                BluetoothGattDescriptor descriptor = notifyChar.getDescriptor(CCCD);
                if (descriptor != null) {
                    descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    if (!g.writeDescriptor(descriptor)) markReady(g);
                } else {
                    markReady(g);
                }
            } catch (Throwable t) {
                showError(t);
            }
            // 某些系统不回调 CCCD 写入结果，这里做兜底，避免一直停在“初始化”
            final BluetoothGatt current = g;
            ui.postDelayed(() -> markReady(current), 1200);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            log("通知订阅结果 status=" + status);
            if (g == gatt && status == BluetoothGatt.GATT_SUCCESS) markReady(g);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            synchronized (writeLock) {
                if (!writeQueue.isEmpty()) writeQueue.poll();
                writeInFlight = false;
            }
            if (status != BluetoothGatt.GATT_SUCCESS) log("写入未确认，status=" + status);
            ui.postDelayed(MainActivity.this::writeNext, 40);
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            byte[] v = characteristic.getValue();
            if (v == null) return;
            if (isBatteryChar(characteristic)) { onBatteryLevel(v); return; }
            if (!isControlChar(characteristic)) {
                log("特征读回 " + characteristic.getUuid() + " = " + hex(v));
                return;
            }
            handleIncoming(v);
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value, int status) {
            if (value == null) return;
            if (isBatteryChar(characteristic)) { onBatteryLevel(value); return; }
            if (!isControlChar(characteristic)) {
                log("特征读回 " + characteristic.getUuid() + " = " + hex(value));
                return;
            }
            handleIncoming(value);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            byte[] v = characteristic.getValue();
            if (v == null) return;
            if (isBatteryChar(characteristic)) { onBatteryLevel(v); return; }
            if (isWqNotify(characteristic)) { onWqBytes(v); return; }
            handleIncoming(v);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (value == null) return;
            if (isBatteryChar(characteristic)) { onBatteryLevel(value); return; }
            if (isWqNotify(characteristic)) { onWqBytes(value); return; }
            handleIncoming(value);
        }
    };

    private boolean isControlChar(BluetoothGattCharacteristic c) {
        if (c == null) return false;
        return c.getUuid().equals(CHAR_WRITE) || c.getUuid().equals(CHAR_NOTIFY);
    }

    private boolean isWqNotify(BluetoothGattCharacteristic c) {
        return wqNotify != null && c != null && c.getUuid().equals(wqNotify.getUuid());
    }

    /** 私有通道的回包：先把原始字节打出来，封装定下来之后再接解析 */
    private void onWqBytes(byte[] v) {
        if (v == null || v.length == 0) return;
        wqBytes += v.length;
        log("私有通道 RX(" + v.length + ") " + hex(v));
        synchronized (sppBuf) { sppBuf.write(v, 0, v.length); }
        for (byte[] block : sppExtractBlocks()) applyStateFrame(block, true);
    }

    private boolean isBatteryChar(BluetoothGattCharacteristic c) {
        return batteryChar != null && c != null && c.getUuid().equals(batteryChar.getUuid());
    }

    /** 标准 Battery Service 的 0x2A19 回报：一个字节 0~100 */
    private void onBatteryLevel(byte[] value) {
        if (value.length < 1) return;
        int pct = value[0] & 0xFF;
        if (pct > 100) return;
        log("标准电量上报 " + pct + "%");
        ui.post(() -> updateBattery(0, pct, false));
    }

    /** 固件版本落地：控制页小字、设置页、按设备缓存 */
    private void applyFirmware(String fw) {
        if (fw == null || fw.trim().isEmpty()) return;
        fwVersion = fw;
        if (target != null) {
            prefs.edit().putString(KEY_FW_PREFIX + target.getAddress(), fw).apply();
        }
        ui.post(() -> {
            if (ctrlFw != null) {
                ctrlFw.setText("固件 " + fw);
                ctrlFw.setVisibility(View.VISIBLE);
            }
            if (infoFw != null) infoFw.setText(fw);
        });
    }

    /**
     * 单独查固件版本：0x0D 的回包只在 SPP 侧送，连上后先问一次，
     * 没拿到就再补两次，避免排在第 6 条被人误以为"读不到"。
     */
    /** 只走 SPP 的机型：通道一通就算就绪，控制与状态都在 SPP 上完成 */
    private void markSppReady() {
        if (ready || target == null || !sppConnected) return;
        ready = true;
        connectTries = 0;
        ui.removeCallbacks(connectWatch);
        log("SPP 通道就绪，控制与状态查询全部走 SPP");
        showControls();
        statusView.setText("已连接");
        statusView.setTextColor(GREEN);
        if (ctrlStatus != null) {
            ctrlStatus.setText("已连接");
            paintStatus(ctrlStatus, true);
        }
        connectionHintView.setText("SPP 通道已连接");
        mainActionView.setText("更换耳机");
        mainActionView.setOnClickListener(v -> toggleDevicePanel());
        linkWatching = true;
        ui.removeCallbacks(linkWatch);
        ui.postDelayed(linkWatch, 2000);
        ui.post(() -> {
            watchCodecBroadcast();
            readPhoneCodec();
        });
        ui.postDelayed(this::requestState, 200);
        ui.postDelayed(() -> askBattery(0), 2200);
        ui.postDelayed(this::verifySppProtocol, 8000);
    }

    /**
     * 连上了但一条回包都没有 —— 说明它不认 rs_common 帧。
     * 官方配置里 ceramics_x 属 f8 协议族，命令字与帧格式都与 StarJoy 不同。
     */
    private void verifySppProtocol() {
        if (!sppOnly || userDisconnect || !ready) return;
        if (sppBytes > 0 || framesReceived > 0) return;
        log("SPP 已连但零回包：这台走 f8 协议族（ceramics-x），与 rs_common 不同，控制暂未接入");
        ui.post(() -> {
            if (connectionHintView != null) {
                connectionHintView.setText("这台使用 f8 协议，控制与状态暂未接入");
            }
        });
    }

    private String deviceTypeName(BluetoothDevice device) {
        try {
            switch (device.getType()) {
                case BluetoothDevice.DEVICE_TYPE_CLASSIC: return "经典";
                case BluetoothDevice.DEVICE_TYPE_LE: return "低功耗";
                case BluetoothDevice.DEVICE_TYPE_DUAL: return "双模";
                default: return "未知";
            }
        } catch (Throwable t) {
            return "未知";
        }
    }

    private String bondName(BluetoothDevice device) {
        try {
            int state = device.getBondState();
            if (state == BluetoothDevice.BOND_BONDED) return "已配对";
            if (state == BluetoothDevice.BOND_BONDING) return "配对中";
            return "未配对";
        } catch (Throwable t) {
            return "未知";
        }
    }

    private void markReady(BluetoothGatt current) {
        if (current != gatt || ready || (writeChar == null && !wqChannel)) return;
        // GATT 回调跑在 binder 线程，这里要改视图，必须切回主线程再继续
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            ui.post(() -> markReady(current));
            return;
        }
        ready = true;
        sppOnly = false;
        ui.removeCallbacks(connectWatch);
        if (target != null) {
            prefs.edit().putString(KEY_LAST_DEVICE, target.getAddress()).apply();
            selectedMode = prefs.getInt(KEY_ANC_PREFIX + target.getAddress(), 0);
            selectedEq = prefs.getInt(KEY_EQ_PREFIX + target.getAddress(), 1);
            codecWireValue = prefs.getInt(KEY_OPT_PREFIX + "codec_" + target.getAddress(), 0);
            promptIdx = prefs.getInt(KEY_OPT_PREFIX + "prompt_" + target.getAddress(), 3);
            gameOn = prefs.getBoolean(KEY_OPT_PREFIX + "game_" + target.getAddress(), false);
            dualOn = prefs.getBoolean(KEY_OPT_PREFIX + "dual_" + target.getAddress(), false);
            touchOn = prefs.getBoolean(KEY_OPT_PREFIX + "touch_" + target.getAddress(), true);
            wearOn = prefs.getBoolean(KEY_OPT_PREFIX + "wear_" + target.getAddress(), true);
        }
        updateEqViews();
        refreshOptionViews();
        connectTries = 0;
        log("控制通道就绪，可使用四档噪声控制");
        linkWatching = true;
        ui.removeCallbacks(linkWatch);
        ui.postDelayed(linkWatch, 2000);
        if (target != null) {
            String cachedFw = prefs.getString(KEY_FW_PREFIX + target.getAddress(), "");
            if (!cachedFw.isEmpty()) {
                fwVersion = "";
                applyFirmware(cachedFw);
            }
        }
        if (!wqChannel) {
            ui.post(() -> connectSpp(target));
            ui.postDelayed(this::requestState, 1500);
        }
        ui.post(() -> {
            watchCodecBroadcast();
            readPhoneCodec();
        });
        if (!wqChannel) ui.postDelayed(this::ensureNotify, 1500);
        ui.post(() -> {
            showControls();
            statusView.setText("已连接");
            statusView.setTextColor(GREEN);
            if (ctrlStatus != null) {
                ctrlStatus.setText("已连接");
                paintStatus(ctrlStatus, true);
            }
            connectionHintView.setText(wqChannel ? "私有通道已连接" : "本地 BLE 已连接");
            mainActionView.setText("更换耳机");
            mainActionView.setOnClickListener(v -> toggleDevicePanel());
        });
        if (wqChannel) ui.postDelayed(this::probeF8OnWq, 900);
        else ui.postDelayed(() -> askBattery(0), 2200);
    }

    /**
     * 兜底：有些机型 CCCD 写入不回调、或第一次订阅实际没生效。
     * 就绪后 4 秒内一帧都没收到，就重新订阅一次，最多 3 次。
     */
    private void ensureNotify() {
        if (!ready || sppOnly) return;
        // 状态回包只从 SPP 送出，BLE 永远收不到 09 一类；SPP 有任何字节就不必再重订阅
        if (framesReceived > 0 || sppBytes > 0) return;
        if (notifyRetryCount >= 3) {
            log("耳机始终没有回传数据，请把耳机从充电仓取出后断开重连");
            return;
        }
        BluetoothGatt current = gatt;
        if (current == null || notifyChar == null) return;
        notifyRetryCount++;
        try {
            current.setCharacteristicNotification(notifyChar, true);
            BluetoothGattDescriptor descriptor = notifyChar.getDescriptor(CCCD);
            if (descriptor != null) {
                descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                current.writeDescriptor(descriptor);
            }
            log("未收到耳机回传，重新订阅通知（第 " + notifyRetryCount + " 次）");
        } catch (Throwable t) {
            showError(t);
        }
        ui.postDelayed(this::ensureNotify, 5000);
    }

    /** 从手机侧读当前 A2DP 编码（LDAC/AAC/SBC…），用来校正界面显示，不向耳机写任何东西 */
    /** 手机侧 A2DP 编码变化广播（隐藏 action，用字符串注册），切 LDAC 后界面自动跟上 */
    private void watchCodecBroadcast() {
        if (codecReceiver != null) return;
        try {
            codecReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!ready) return;
                    log("系统编码配置变化，重读当前编码");
                    ui.postDelayed(MainActivity.this::readPhoneCodec, 600);
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction("android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED");
            filter.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
            registerReceiver(codecReceiver, filter);
        } catch (Throwable t) {
            log("编码变化广播不可用：" + t.getClass().getSimpleName());
        }
    }

    /** App 进程活着时动态监听 A2DP 连接，给静态 receiver 兜底，降低"开盖偶尔不弹" */
    private void watchLidLive() {
        if (lidLiveReceiver != null) return;
        try {
            lidLiveReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    handleLidLiveBroadcast(intent);
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
            registerReceiver(lidLiveReceiver, filter);
        } catch (Throwable t) {
            log("动态监听蓝牙连接失败：" + t.getClass().getSimpleName());
        }
    }

    private void handleLidLiveBroadcast(Intent intent) {
        try {
            if (intent == null) return;
            if (foreground) return; // App 在前台不弹，用户正看着界面里的电量
            if (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) != BluetoothProfile.STATE_CONNECTED) return;
            if (!lidPopupOn || !LidPopupOverlay.canShow(this)) return;
            BluetoothDevice device;
            if (Build.VERSION.SDK_INT >= 33) {
                device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            } else {
                device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            }
            if (device == null) return;
            String address = device.getAddress();
            if (address == null) return;
            boolean saved = false;
            for (String s : savedAddrs) {
                if (s != null && s.equalsIgnoreCase(address)) {
                    saved = true;
                    break;
                }
            }
            if (!saved) return;
            if (lidMode == 0) {
                String name = nameOf(device);
                int b = caseCache > 0 ? caseCache : 0;
                LidPopupOverlay.show(this, name, lastRealL, lastRealR, b);
            } else {
                startTakeOutWatch(address);
            }
        } catch (Throwable ignored) {
        }
    }

    private void readPhoneCodec() {
        if (adapter == null || target == null) return;
        try {
            if (a2dp == null) {
                if (a2dpRequested) return;
                a2dpRequested = true;
                adapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
                    @Override
                    public void onServiceConnected(int profile, BluetoothProfile proxy) {
                        if (profile == BluetoothProfile.A2DP && proxy instanceof android.bluetooth.BluetoothA2dp) {
                            a2dp = (android.bluetooth.BluetoothA2dp) proxy;
                            applyPhoneCodecAsync();
                        }
                    }

                    @Override
                    public void onServiceDisconnected(int profile) {
                        a2dp = null;
                        a2dpRequested = false;
                    }
                }, BluetoothProfile.A2DP);
                return;
            }
            applyPhoneCodecAsync();
        } catch (Throwable t) {
            log("读取手机侧编码失败：" + t.getMessage());
        }
    }

    /** 反射读 A2DP 编码在切协议时可能阻塞，放后台线程，避免卡住界面 */
    private void applyPhoneCodecAsync() {
        new Thread(this::applyPhoneCodec, "codec-read").start();
    }

    private void applyPhoneCodec() {
        if (a2dp == null || target == null) return;
        try {
            java.lang.reflect.Method m = android.bluetooth.BluetoothA2dp.class
                    .getMethod("getCodecStatus", BluetoothDevice.class);
            Object status = m.invoke(a2dp, target);
            if (status == null) return;
            Object config = status.getClass().getMethod("getCodecConfig").invoke(status);
            if (config == null) return;
            int type = (int) config.getClass().getMethod("getCodecType").invoke(config);
            String phoneName = String.valueOf(config.getClass().getMethod("getCodecName").invoke(config));
            int wire = phoneCodecToWire(type, phoneName);
            log("手机侧当前编码：" + phoneName + "（type=" + type + "）");
            if (wire >= 0) {
                final int w = wire;
                ui.post(() -> applyCodec(w, false));
            }
        } catch (Throwable t) {
            log("手机侧编码接口不可用：" + t.getClass().getSimpleName());
        }
    }

    /** 把 A2DP 的 codecType 映射到本协议 wire 值；不认识就返回 -1 */
    private int phoneCodecToWire(int type, String name) {
        String n = name == null ? "" : name.toUpperCase();
        if (n.contains("LDAC")) return 1;
        if (n.contains("LHDC")) return 2;
        if (n.contains("LC3")) return 3;
        if (n.contains("AAC")) return 0;
        if (n.contains("SBC")) return 0;
        return -1;
    }

    /** BLE FE 通道回包：DD 帧，拆出 data 后交给统一状态分发。 */
    private void handleIncoming(byte[] value) {
        if (value == null || value.length < 6) return;
        if ((value[0] & 0xFF) != 0xDD) return;
        int[] frame = sppFrame(value, 0);
        if (frame == null) return;
        int end = frame[1];
        log("← BLE " + hex(value));
        // 一帧里可能连着多个 LTV 块（整包查询的回包就是这样），逐块分发
        int pos = 2;
        while (pos < end) {
            int length = value[pos] & 0xFF;
            int next = pos + 1 + length;
            if (length < 1 || next > end) break;
            framesReceived++;
            byte[] data = java.util.Arrays.copyOfRange(value, pos + 1, next);
            applyStateFrame(data, false);
            pos = next;
        }
    }

    /**
     * 统一处理一个状态块（data[0]=命令字，其后为参数），BLE 与 SPP 共用。
     * 状态码对应关系：09=降噪 / 2A=音效 / 2B=编码 / 0C=电量 / 0D=固件 等。
     */
    private void applyStateFrame(byte[] data, boolean fromSpp) {
        if (data == null || data.length < 1) return;
        int command = data[0] & 0xFF;
        // 收到非 ACK 的有效协议帧才算验通；仅连上 SPP 或只看到 FE 服务都不算。
        if (command != 0xFE && target != null) {
            registerControllable(target, "收到 0x" + String.format("%02X", command) + " 协议回包");
        }
        // 电量帧是固件自己定时推的，不代表设置类状态已回，单独记一类
        if (command != 0xFE) probeHits.add(String.format("0x%02X", command));
        if (fromSpp) log("⟵ SPP 0x" + String.format("%02X", command) + " len=" + data.length);
        if (command == 0x01 && data.length >= 3) {
            StringBuilder sb = new StringBuilder();
            boolean any = false;
            for (int i = 1; i + 1 < data.length; i += 2) {
                int key = data[i] & 0xFF;
                int act = data[i + 1] & 0xFF;
                int index = gestureIndexOf(key);
                if (index < 0 || act > 8) continue;
                gestureActions[index] = act;
                any = true;
                sb.append(GESTURE_SHORT[index]).append('=').append(ACTION_NAMES[act]).append(' ');
            }
            if (any) {
                log("⟵ 触摸手势 " + sb.toString().trim());
                ui.post(this::refreshGestureRows);
            }
        }
        if (command == 0x0C && data.length >= 2) {
            int left;
            int right;
            int box;
            boolean lDocked = false;
            boolean rDocked = false;
            if (overEar) {
                // 头戴只有一个电量，固件把它放在最后一格（实测 0C 00 00 4D = 77%）
                left = batteryLevel(data[data.length - 1]);
                right = left;
                box = 0;
            } else {
                // TWS 回 左/右/仓 三个值，也可能只回两个或一个；
                // 电量字节最高位是在仓标志：入仓那只耳机显示横线（未连接）
                byte lRaw = data[1];
                byte rRaw = data.length > 2 ? data[2] : data[1];
                lDocked = (lRaw & 0x80) != 0;
                rDocked = (rRaw & 0x80) != 0;
                left = lDocked ? -1 : batteryLevel(lRaw);
                right = rDocked ? -1 : batteryLevel(rRaw);
                box = data.length > 3 ? batteryLevel(data[3]) : 0;
            }
            if (box < 0 || (!lDocked && left < 0) || (!rDocked && right < 0)) {
                StringBuilder raw = new StringBuilder();
                for (int i = 1; i < data.length && i < 4; i++) raw.append(data[i] & 0xFF).append('/');
                log("电量回包超出范围（" + raw + "），本帧丢弃");
                return;
            }
            if (target != null) {
                prefs.edit().putString(KEY_BATT_PREFIX + target.getAddress(),
                        left + "," + right + "," + box + "," + System.currentTimeMillis()).apply();
            }
            // 弹窗要的是"能看见的数"：入仓标志只影响控制页横线，这里仍取字节里的真实电量；
            // 固件在仓且充电时可能报 0，那就退回上一次读到的值
            int popL = left;
            int popR = right;
            if (lDocked || rDocked) {
                int rawL = batteryLevel(data[1]);
                int rawR = batteryLevel(data.length > 2 ? data[2] : data[1]);
                popL = rawL > 0 ? rawL : lastRealL;
                popR = rawR > 0 ? rawR : lastRealR;
            }
            if (popL > 0) lastRealL = popL;
            if (popR > 0) lastRealR = popR;
            if (popL > 0 || popR > 0) {
                prefs.edit().putString("batt_real", lastRealL + "," + lastRealR).apply();
            }
            String key = left + "/" + right + "/" + box;
            boolean firstFrame = !batteryReported;
            if (!batteryReported) {
                batteryReported = true;
                log("收到本轮首包电量 L=" + left + " R=" + right + " 仓=" + box
                        + "（弹窗开关 " + (lidPopupOn ? "开" : "关") + "）");
            }
            // 无条件跟踪"刚取出"瞬间（不依赖弹窗开关/前台，避免前台取出后切后台又补弹）
            boolean dockedNow = lDocked && rDocked;
            boolean justOut = !dockedNow && lastDockedBoth;
            lastDockedBoth = dockedNow;
            if (dockedNow) lidPopupShown = false;
            // 弹窗逻辑：App 在前台不弹（用户正看着界面里的电量，桌面卡就是"点开 App 弹一次"的 bug）；
            // 开盖就弹 = 只在首包判断；取出再弹 = 只在"刚取出"那一瞬间判断
            if (lidPopupOn && !foreground && LidPopupOverlay.canShow(this)) {
                String popName = target == null ? "" : nameOf(target);
                boolean wantPop = lidMode == 0 ? firstFrame : justOut;
                if (wantPop && !lidPopupShown) {
                    lidPopupShown = true;
                    log(lidMode == 0 ? "开盖拿到电量，弹出电量卡" : "检测到耳机取出，弹出电量卡");
                    // 广播可能已经秒弹了，这里用 updateOrShow：卡片在屏就只填真实值，
                    // 不再重播动画，避免和广播那条撞出"弹两次"
                    LidPopupOverlay.updateOrShow(this, popName, popL, popR, box);
                }
            }
            if (!key.equals(lastBattery)) {
                lastBattery = key;
                long now = SystemClock.elapsedRealtime();
                boolean leftCharging = trackCharging(0, left, now);
                boolean rightCharging = trackCharging(1, right, now);
                // 仓电量只有在耳机确实在仓里（在仓标志置位 / 充电推断 / 两耳满电）时才可信；
                // 耳机取出后固件仍会沿用上一帧的仓电量，这里必须丢掉，否则一直显示上次读数
                boolean docked = lDocked || rDocked || leftCharging || rightCharging || (left >= 100 && right >= 100);
                int caseShown = (docked && box > 0) ? box : 0;
                if (caseShown > 0) {
                    caseCache = caseShown;
                    caseCacheAt = System.currentTimeMillis();
                    if (target != null) prefs.edit()
                            .putInt(KEY_CASE_PREFIX + target.getAddress(), caseShown)
                            .putLong(KEY_CASE_AT_PREFIX + target.getAddress(), caseCacheAt).apply();
                }
                log("电量上报 L=" + left + " R=" + right + " 仓=" + box
                        + (lDocked ? "（左耳在仓）" : "")
                        + (rDocked ? "（右耳在仓）" : "")
                        + (leftCharging || rightCharging ? "（推断在仓充电）" : "")
                        + (caseShown == 0 && box > 0 ? "（耳机不在仓，仓电量已忽略）" : ""));
                final int fLeft = left, fRight = right, fCase = caseShown > 0 ? caseShown : caseCache;
                ui.post(() -> {
                    updateBattery(0, fLeft, false);
                    updateBattery(1, fRight, false);
                    updateBattery(2, fCase, true);
                });
            }
        } else if (command == 0x2A && data.length >= 2) {
            int wire = data[1] & 0xFF;
            int uiIndex = -1;
            int[] wires = eqWire();
            for (int i = 0; i < wires.length; i++) {
                if (wires[i] == wire) { uiIndex = i; break; }
            }
            if (uiIndex >= 0) {
                log("耳机确认音效：" + eqName(uiIndex) + "（wire=" + wire + "）");
                final int idx = uiIndex;
                ui.post(() -> {
                    selectedEq = idx;
                    if (target != null) prefs.edit().putInt(KEY_EQ_PREFIX + target.getAddress(), idx).apply();
                    updateEqViews();
                });
            }
        } else if (command == 0x2B && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 6) {
                codecReported = true;
                log("耳机确认编码：" + codecName(v));
                ui.post(() -> applyCodec(v, true));
            } else {
                log("耳机上报编码值 " + v + "（超出已知范围，未改动界面）");
            }
        } else if (command == 0x2E && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 5) {
                log("耳机确认提示音等级：" + PROMPT_NAMES[v]);
                ui.post(() -> { promptIdx = v; remember("prompt", v); paintTrack(promptViews, v); });
            }
        } else if (command == 0x2F && data.length >= 2) {
            int v = data[1] & 0xFF;
            String name = v >= 1 && v <= 4 ? FIND_NAMES[v - 1] : ("事件 " + v);
            log("查找设备回包：" + name + "（一次性事件，不做选中态）");
        } else if (command == 0x0E && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 1) {
                log("耳机确认游戏模式：" + (v == 1 ? "开" : "关"));
                ui.post(() -> { gameOn = v == 1; remember("game", gameOn); if (gameToggle != null) gameToggle.setChecked(gameOn); });
            }
        } else if (command == 0x32 && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 1) {
                log("耳机确认双设备连接：" + (v == 1 ? "开" : "关"));
                ui.post(() -> { dualOn = v == 1; remember("dual", dualOn); if (dualToggle != null) dualToggle.setChecked(dualOn); });
            }
        } else if (command == 0x07 && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 1) {
                boolean on = v == 0;
                log("耳机确认触摸控制：" + (on ? "开" : "关"));
                ui.post(() -> { touchOn = on; remember("touch", on); if (touchToggle != null) touchToggle.setChecked(on); });
            }
        } else if (command == 0x08 && data.length >= 2) {
            int v = data[1] & 0xFF;
            if (v <= 1) {
                boolean on = v == 0;
                log("耳机确认入耳检测：" + (on ? "开" : "关"));
                ui.post(() -> { wearOn = on; remember("wear", on); if (wearToggle != null) wearToggle.setChecked(on); });
            }
        } else if (command == 0x0D && data.length >= 2) {
            boolean ascii = true;
            for (int i = 1; i < data.length; i++) {
                int c = data[i] & 0xFF;
                if (c < 0x20 || c > 0x7E) { ascii = false; break; }
            }
            String fw;
            if (ascii) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < data.length; i++) sb.append((char) (data[i] & 0xFF));
                String raw = sb.toString();
                fw = raw.length() == 3
                        ? raw.charAt(0) + "." + raw.charAt(1) + "." + raw.charAt(2)
                        : raw;
            } else if (data.length >= 4) {
                fw = (data[1] & 0xFF) + "." + (data[2] & 0xFF) + "." + (data[3] & 0xFF);
            } else {
                // 只回一个字节也照实显示，总比一直空着好
                fw = String.valueOf(data[1] & 0xFF);
            }
            log("耳机固件版本：" + fw);
            final String fwText = fw;
            applyFirmware(fwText);
        } else if (command == 0x36 && data.length >= 5) {
            int mask = (data[1] & 1) | ((data[2] & 1) << 1) | ((data[3] & 1) << 2) | ((data[4] & 1) << 3);
            StringBuilder sb = new StringBuilder();
            String[] names = {"降噪", "风噪", "正常", "通透"};
            for (int i = 0; i < 4; i++) {
                if ((mask & (1 << i)) != 0) sb.append(names[i]).append(' ');
            }
            log("耳机上报档位组合（0x36）= " + sb.toString().trim() + "（mask=" + mask + "）");
        } else if (command == 0x09 && data.length >= 2) {
            int mode = data[1] & 0xFF;
            if (mode == 6) {
                log("耳机处于极限降噪（本机四档 UI 不展示，仅记录）");
            } else if (mode >= 1 && mode <= 4) {
                ancReported = true;
                int idx = ancIndexOf(mode);
                log("耳机确认当前模式：" + (idx >= 0 ? modeLabels()[idx] : ("wire " + mode)));
                // 刚主动切过降噪，耳机切档过渡期会先回旧档；短暂忽略不同档回读，避免界面来回跳
                final long since = SystemClock.elapsedRealtime() - ancSwitchAt;
                if (since < 800 && mode != selectedMode) {
                    log("过渡态回读（切档后 " + since + "ms），暂不覆盖界面");
                    return;
                }
                ui.post(() -> {
                    selectedMode = mode;
                    if (target != null) prefs.edit().putInt(KEY_ANC_PREFIX + target.getAddress(), mode).apply();
                    updateModeViews();
                });
            }
        }
    }

    /**
     * 判断这只耳机是不是刚被放进仓里充电。
     * 依据：百分比从低位短时间内直接跳到 100（充电把电压顶高，固件按电压估成满电）。
     */
    /** 电量字节：最高位是“在仓”标志，低 7 位才是百分比；超范围返回 -1 */
    private int batteryLevel(byte raw) {
        int v = raw & 0x7F;
        return v > 100 ? -1 : v;
    }

    private boolean trackCharging(int index, int value, long now) {
        if (index < 0 || index > 1 || value < 0) return false;
        int prev = batteryLastValue[index];
        long prevAt = batteryLastAt[index];
        boolean charging = batteryCharging[index];
        if (value < 100) {
            charging = false;
        } else if (prev >= 0 && prev < 100 && prevAt > 0 && now - prevAt < 180000L) {
            charging = true;
        }
        batteryLastValue[index] = value;
        batteryLastAt[index] = now;
        batteryCharging[index] = charging;
        return charging;
    }

    /** 仓电量的来源时间：耳机取出后固件报 0，这里显示的是上次在仓时读到的那次 */
    private void showCaseHint() {
        String when = caseCacheAt > 0
                ? new java.text.SimpleDateFormat("MM月dd日 HH:mm", java.util.Locale.CHINA)
                    .format(new java.util.Date(caseCacheAt))
                : "尚未记录";
        String message = caseCache > 0
                ? "充电仓 " + caseCache + "% 是 " + when + " 在仓时读到的值"
                : "还没有读到过充电仓电量，把耳机放回仓里即可读到";
        errView.setText(message);
        errView.setVisibility(View.VISIBLE);
        ui.postDelayed(() -> errView.setVisibility(View.GONE), 6000);
    }

    private void updateBattery(int index, int value, boolean hideZero) {
        if (value >= 255 || value < 0) {
            batteryText[index].setText("—");
            batteryText[index].setTextColor(INK);
            if (batteryBars[index] != null) batteryBars[index].setLevel(-1);
            return;
        }
        int safe = Math.max(0, Math.min(100, value));
        boolean charging = index <= 1 && batteryCharging[index];
        batteryText[index].setText(hideZero && safe == 0 ? "—" : safe + "%");
        batteryText[index].setTextColor(INK);
        if (batteryBars[index] != null) {
            batteryBars[index].setLevel(hideZero && safe == 0 ? -1 : safe);
        }
        if (batteryNote != null) {
            boolean anyCharging = batteryCharging[0] || batteryCharging[1];
            batteryNote.setVisibility(anyCharging ? View.VISIBLE : View.GONE);
        }
    }

    /** 回填 10 分钟内的上次电量，真实读数一到就被覆盖 */
    private void loadCachedBattery(BluetoothDevice device) {
        if (device == null || prefs == null || batteryText[0] == null) return;
        String raw = prefs.getString(KEY_BATT_PREFIX + device.getAddress(), null);
        if (raw == null) return;
        caseCache = prefs.getInt(KEY_CASE_PREFIX + device.getAddress(), -1);
        caseCacheAt = prefs.getLong(KEY_CASE_AT_PREFIX + device.getAddress(), 0L);
        String[] parts = raw.split(",");
        if (parts.length < 4) return;
        try {
            long at = Long.parseLong(parts[3]);
            if (System.currentTimeMillis() - at > 600000L) return;
            int left = Integer.parseInt(parts[0]);
            int right = Integer.parseInt(parts[1]);
            int box = Integer.parseInt(parts[2]);
            if (left < 0 || left > 100 || right < 0 || right > 100 || box < 0 || box > 100) return;
            updateBattery(0, left, false);
            updateBattery(1, right, false);
            updateBattery(2, box > 0 ? box : caseCache, true);
            log("回填上次电量 " + left + "/" + right + "/" + box + "（等待耳机上报覆盖）");
        } catch (Throwable ignored) { }
    }

    private void resetBattery() {
        lastBattery = "";
        caseCache = -1;
        caseCacheAt = 0L;
        for (int i = 0; i < 3; i++) {
            batteryText[i].setText("—");
            batteryText[i].setTextColor(INK);
            if (batteryBars[i] != null) batteryBars[i].setLevel(-1);
            batteryCharging[i] = false;
            batteryLastValue[i] = -1;
            batteryLastAt[i] = 0L;
        }
        if (batteryNote != null) batteryNote.setVisibility(View.GONE);
    }

    /** SPP 或 BLE 任一条通着就能发命令（官方走 SPP，我们也以 SPP 为主） */
    private boolean canSend() {
        return (sppConnected && sppOut != null) || (ready && gatt != null && writeChar != null);
    }

    /** 唯一的发送入口：仅允许 09 + 01..04，杜绝空 09 和任意命令。 */
    private void setAncMode(int mode) {
        if (mode < 1 || mode > 4) return;
        if (!canSend()) {
            log("耳机尚未就绪，未发送命令");
            return;
        }
        selectedMode = mode;
        ancSwitchAt = SystemClock.elapsedRealtime();
        if (target != null) prefs.edit().putInt(KEY_ANC_PREFIX + target.getAddress(), mode).apply();
        updateModeViews();
        int label = ancIndexOf(mode);
        sendFrame(new byte[]{(byte) 0x09, (byte) mode},
                "切换为「" + (label >= 0 ? modeLabels()[label] : ("wire " + mode)) + "」");
    }

    /** 音效四档：命令字 0x2A + wire 档位（与 ANC 同一套安全写入口）。 */
    private void setEqMode(int uiIndex) {
        if (uiIndex < 0 || uiIndex > 3) return;
        if (!canSend()) {
            log("耳机尚未就绪，未发送音效命令");
            return;
        }
        selectedEq = uiIndex;
        if (target != null) prefs.edit().putInt(KEY_EQ_PREFIX + target.getAddress(), uiIndex).apply();
        updateEqViews();
        int wire = eqWire()[uiIndex];
        sendFrame(new byte[]{(byte) 0x2A, (byte) wire},
                "切换音效「" + eqName(uiIndex) + "」 wire=" + wire);
    }

    private void remember(String key, int value) {
        if (target == null) return;
        prefs.edit().putInt(KEY_OPT_PREFIX + key + "_" + target.getAddress(), value).apply();
    }

    private void remember(String key, boolean value) {
        if (target == null) return;
        prefs.edit().putBoolean(KEY_OPT_PREFIX + key + "_" + target.getAddress(), value).apply();
    }

    private String codecName(int wire) {
        return wire >= 0 && wire < CODEC_NAMES.length ? CODEC_NAMES[wire] : ("未知" + wire);
    }

    /** 高品质音频：0x2B + wire 值，只列出耳机真正支持的编码 */
    private void setCodec(int pos) {
        if (pos < 0 || pos >= codecWire.size()) return;
        int wire = codecWire.get(pos);
        applyCodec(wire, false);
        sendFrame(new byte[]{(byte) 0x2B, (byte) wire}, "切换编码「" + codecName(wire) + "」");
    }

    /** 选中某个 wire 编码；只认 AAC/LDAC，其他值只写日志、不动界面 */
    private void applyCodec(int wire, boolean reported) {
        if (wire < 0 || wire > 6) return;
        if (!codecWire.contains(wire)) {
            log("耳机上报 " + codecName(wire) + "（本机只支持 AAC/LDAC，未加入选项）");
            return;
        }
        codecWireValue = wire;
        codecPos = codecWire.indexOf(wire);
        codecConfirmed = true;
        paintTrack(codecViews, codecPos);
        remember("codec", wire);
    }

    /** 只按 codecWire 里的项铺格子，避免把耳机不支持的编码画出来 */
    private void buildCodecTrack() {
        if (codecTrack == null) return;
        codecTrack.removeAllViews();
        for (int i = 0; i < codecWire.size(); i++) {
            final int pos = i;
            int wire = codecWire.get(i);
            TextView chip = text(codecName(wire), 11, 0xFF5A5F67, false);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setOnClickListener(v -> setCodec(pos));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.setMargins(dp(2), 0, dp(2), 0);
            codecViews[i] = chip;
            codecTrack.addView(chip, lp);
        }
        for (int i = codecWire.size(); i < codecViews.length; i++) codecViews[i] = null;
        paintTrack(codecViews, codecConfirmed ? codecPos : -1);
    }

    /** 提示音等级：0x2E + 00..05 */
    private void setPromptLevel(int index) {
        if (index < 0 || index > 5) return;
        promptIdx = index;
        paintTrack(promptViews, index);
        remember("prompt", index);
        sendFrame(new byte[]{(byte) 0x2E, (byte) index}, "提示音等级设为 " + PROMPT_NAMES[index]);
    }

    /** 查找耳机：0x2F 1左 / 2右 / 3双耳 / 4停止（一次性动作，不做选中态；头戴无此功能） */
    private boolean findSupported() {
        return !overEar;
    }
    private void findEar(int index) {
        if (index < 0 || index > 3 || !findSupported()) return;
        sendFrame(new byte[]{(byte) 0x2F, (byte) (index + 1)},
                "查找设备：" + FIND_NAMES[index]);
    }

    /** 游戏模式 0x0E、双设备 0x32、触摸 0x07、入耳 0x08（后两个启用值是 00） */
    private void setGameMode(boolean on) {
        gameOn = on;
        if (gameToggle != null) gameToggle.setChecked(on);
        remember("game", on);
        sendFrame(new byte[]{(byte) 0x0E, (byte) (on ? 1 : 0)}, "游戏模式 " + (on ? "开" : "关"));
    }

    private void setMultipoint(boolean on) {
        dualOn = on;
        if (dualToggle != null) dualToggle.setChecked(on);
        remember("dual", on);
        sendFrame(new byte[]{(byte) 0x32, (byte) (on ? 1 : 0)}, "双设备连接 " + (on ? "开" : "关"));
    }

    private void setTouchControl(boolean on) {
        touchOn = on;
        if (touchToggle != null) touchToggle.setChecked(on);
        remember("touch", on);
        sendFrame(new byte[]{(byte) 0x07, (byte) (on ? 0 : 1)}, "触摸控制 " + (on ? "开" : "关"));
    }

    private void setWearDetect(boolean on) {
        wearOn = on;
        if (wearToggle != null) wearToggle.setChecked(on);
        remember("wear", on);
        sendFrame(new byte[]{(byte) 0x08, (byte) (on ? 0 : 1)}, "入耳检测 " + (on ? "开" : "关"));
    }

    private void refreshOptionViews() {
        applyCodec(codecWireValue, false);
        paintTrack(promptViews, promptIdx);
        paintTrack(findViews, -1);
        if (gameToggle != null) gameToggle.setChecked(gameOn);
        if (dualToggle != null) dualToggle.setChecked(dualOn);
        if (touchToggle != null) touchToggle.setChecked(touchOn);
        if (wearToggle != null) wearToggle.setChecked(wearOn);
    }

    private void updateEqViews() {
        if (eqViews == null) return;
        for (int i = 0; i < eqViews.length; i++) {
            if (eqViews[i] == null) continue;
            boolean active = selectedEq == i;
            eqViews[i].setTextColor(active ? INK : 0xFF5A5F67);
            eqViews[i].setBackground(active ? frostChip() : null);
        }
    }

    /** 发送一条已确认安全的控制命令（DD 帧头，与 ANC 完全同构，复用串行写队列）。 */
    private void sendFrame(byte[] payload, String desc) {
        if (payload == null || payload.length == 0) return;
        // 官方走 SPP，我们也走 SPP；SPP 没连上才退回 BLE
        if (sppConnected && sppOut != null && sendSppFrame(payload, desc)) return;
        sendBleFrame(payload, desc);
    }

    /** 强制走 BLE（SPP 通着时用来做双通道补发） */
    private void sendBleFrame(byte[] payload, String desc) {
        if (payload == null || payload.length == 0) return;
        if (wqChannel) {
            if (!ready || gatt == null || wqWrite == null) {
                log("耳机尚未就绪，未发送" + desc);
                return;
            }
            if (f8Encap < 0) {
                log("外层封装还没定，先不发" + desc);
                return;
            }
            writeWq(buildEncap(f8Encap, payload, seqCounter++ & 0xFF), desc);
            return;
        }
        if (!ready || gatt == null || writeChar == null) {
            log("耳机尚未就绪，未发送" + desc);
            return;
        }
        int length = payload.length;
        byte[] frame = new byte[length + 5];
        frame[0] = (byte) 0xDD;
        frame[1] = (byte) (seqCounter++ & 0xFF);
        frame[2] = (byte) length;
        System.arraycopy(payload, 0, frame, 3, length);
        int sum = 0;
        for (int i = 0; i < length + 3; i++) sum += frame[i] & 0xFF;
        frame[length + 3] = (byte) (sum & 0xFF);
        frame[length + 4] = (byte) 0xAA;
        synchronized (writeLock) {
            writeQueue.offer(frame);
        }
        log(desc + "  " + hex(frame));
        writeNext();
    }

    /** 私有透传通道只支持无响应写，没有写回执，直接塞进去 */
    private void writeWq(byte[] frame, String desc) {
        BluetoothGatt current = gatt;
        if (current == null || wqWrite == null) return;
        wqWrite.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        wqWrite.setValue(frame);
        boolean ok = current.writeCharacteristic(wqWrite);
        log(desc + (ok ? "  " : "（写入被拒）  ") + hex(frame));
    }

    /** 私有通道已订阅：先定外层封装，谁换回字节就用谁 */
    private void probeF8OnWq() {
        if (!wqChannel || userDisconnect || f8Encap >= 0) return;
        log("私有通道已订阅，开始试 F8 外层封装（只发只读查询）");
        wqProbe(0);
    }

    private void wqProbe(final int idx) {
        if (!wqChannel || userDisconnect || gatt == null || wqWrite == null) return;
        if (idx > 5) {
            log("六种封装在这条私有通道上也零回包");
            ui.post(() -> {
                if (connectionHintView != null) {
                    connectionHintView.setText("这台的控制帧格式还没定\n需要抓一次官方 App 的蓝牙日志");
                }
            });
            return;
        }
        final int before = wqBytes;
        // 电量查询的回包最短（4 字节），最适合当封装探测的探针
        writeWq(buildEncap(idx, PROBES[2], seqCounter++ & 0xFF),
                "F8 候选 " + (idx + 1) + " 查询电量");
        ui.postDelayed(() -> {
            if (wqBytes > before) {
                f8Encap = idx;
                log("F8 候选 " + (idx + 1) + " 有回包，锁定这个封装，补发整包查询");
                ui.postDelayed(() -> {
            sendBleFrame(getInfoPayload(), "F8 getInfo 整包");
            sendBleFrame(PROBES[2], "F8 单查电量");
        }, 600);
                return;
            }
            wqProbe(idx + 1);
        }, 1200);
    }

    private void writeNext() {
        final byte[] next;
        synchronized (writeLock) {
            if (writeInFlight || writeQueue.isEmpty()) return;
            next = writeQueue.peek();
            writeInFlight = true;
        }
        BluetoothGatt current = gatt;
        if (current == null || writeChar == null || !ready) {
            synchronized (writeLock) {
                writeQueue.clear();
                writeInFlight = false;
            }
            return;
        }
        try {
            writeChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            writeChar.setValue(next);
            if (!current.writeCharacteristic(writeChar)) {
                synchronized (writeLock) {
                    if (!writeQueue.isEmpty()) writeQueue.poll();
                    writeInFlight = false;
                }
                log("系统暂未接受写入，请再点一次");
            }
        } catch (Throwable t) {
            synchronized (writeLock) {
                writeQueue.clear();
                writeInFlight = false;
            }
            showError(t);
        }
    }

    private void closeGatt() {
        BluetoothGatt current = gatt;
        gatt = null;
        ready = false;
        if (current != null) {
            try { current.disconnect(); } catch (Throwable ignored) { }
            try { current.close(); } catch (Throwable ignored) { }
        }
    }

    // ==================== SPP 状态读取通道（官方 App 同款 getInfo） ====================

    /**
     * SPP 通道逐级探测：先按 SDP 记录的 UUID（安全），再试不安全 socket，
     * 最后按通道号 1..6 反射直连——用来排查“连得上却没有字节回来”。
     * 任何一级收到字节就停，并把原始字节打进日志。
     */
    private void connectSpp(final BluetoothDevice device) {
        connectSppStage(device, 0);
    }

    private String sppStageName(int stage) {
        switch (stage) {
            case 0: return "安全 UUID";
            case 1: return "不安全 UUID";
            default: return "反射通道 " + (stage - 1);
        }
    }

    private android.bluetooth.BluetoothSocket openSppSocket(BluetoothDevice device, int stage) throws Exception {
        if (stage == 0) return device.createRfcommSocketToServiceRecord(SPP_UUID);
        if (stage == 1) return device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
        int channel = stage - 1;
        java.lang.reflect.Method method = device.getClass().getMethod("createRfcommSocket", int.class);
        return (android.bluetooth.BluetoothSocket) method.invoke(device, channel);
    }

    private void connectSppStage(final BluetoothDevice device, final int stage) {
        if (device == null || sppConnected || sppConnecting || userDisconnect || stage > 7) return;
        sppConnecting = true;
        final String how = sppStageName(stage);
        new Thread(() -> {
            android.bluetooth.BluetoothSocket socket = null;
            boolean ok = false;
            try {
                socket = openSppSocket(device, stage);
                if (socket == null) throw new java.io.IOException("socket 为空");
                socket.connect();
                sppSocket = socket;
                sppIn = socket.getInputStream();
                sppOut = socket.getOutputStream();
                sppConnected = true;
                sppConnecting = false;
                sppSeq = 1;
                ok = true;
                sppBytes = 0;
                log("SPP 已连接（" + how + "）");
                if (sppOnly) ui.post(MainActivity.this::markSppReady);
                byte[] buf = new byte[512];
                int n;
                while (sppConnected) {
                    n = sppIn.read(buf);
                    if (n < 0) break;
                    if (n > 0) sppOnBytes(buf, n);
                }
                log("SPP 通道已断开（" + how + "）");
            } catch (Throwable t) {
                sppConnecting = false;
                log("SPP 连接失败（" + how + "）：" + t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : " " + t.getMessage()));
            } finally {
                if (ok) {
                    closeSpp();
                } else {
                    sppConnecting = false;
                    try { if (socket != null) socket.close(); } catch (Throwable ignored) { }
                }
                if (!ok && !userDisconnect && target != null && (ready || sppOnly) && stage < 7) {
                    ui.postDelayed(() -> connectSppStage(target, stage + 1), 1200);
                } else if (!ok && stage >= 7) {
                    log("SPP 七种通道全部连不上；实时状态只能靠 BLE 主动上报");
                    ui.post(this::updateModeViews);
                }
            }
        }, "spp-connect").start();
    }

    private void closeSpp() {
        sppConnected = false;
        sppConnecting = false;
        android.bluetooth.BluetoothSocket s = sppSocket;
        sppSocket = null;
        sppIn = null;
        sppOut = null;
        synchronized (sppBuf) { sppBuf.reset(); }
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    /**
     * 连上后要一次当前状态。本机固件对 FA 整包只回 ACK，
     * 所以改成一命令一帧逐条问，日志里能直接看出哪条真能回。
     */
    /** 降噪当前档 / 当前编码：本机固件对这两条常常只回 ACK，慢节奏多问几轮 */
    private void probeKey(int attempt) {
        if (attempt > 2) {
            log("降噪档与编码四次查询都没有回包，改由写入回执确认");
            return;
        }
        if (!ready && !(sppConnected && sppOut != null)) {
            ui.postDelayed(() -> probeKey(attempt), 1000);
            return;
        }
        if (ancReported && codecReported) return;
        if (!ancReported) {
            byte[] q = PROBES[1];
            log("查询降噪档 第 " + (attempt + 1) + " 次");
            if (sppConnected && sppOut != null) sendSppFrame(q, "SPP 查询降噪");
            else sendBleFrame(q, "BLE 查询降噪");
        }
        ui.postDelayed(() -> {
            if (codecReported) return;
            byte[] q = PROBES[4];
            log("查询当前编码 第 " + (attempt + 1) + " 次");
            if (sppConnected && sppOut != null) sendSppFrame(q, "SPP 查询编码");
            else sendBleFrame(q, "BLE 查询编码");
        }, 450);
        ui.postDelayed(() -> probeKey(attempt + 1), 1000);
    }

    /** 电量一直没到就单独补问几次：有的固件只在被问时回 0C */
    private void askBattery(final int attempt) {
        if (lastBattery != null && !lastBattery.isEmpty()) return;
        if (attempt >= 3) {
            log("电量单独补问三次仍无回包");
            return;
        }
        if (userDisconnect) return;
        if (!ready && !(sppConnected && sppOut != null)) {
            ui.postDelayed(() -> askBattery(attempt), 1200);
            return;
        }
        if (wqChannel && f8Encap < 0) return;
        log("电量单独补问 第 " + (attempt + 1) + " 次");
        if (sppConnected && sppOut != null) sendSppFrame(BATTERY_QUERY, "SPP 查询电量");
        else sendBleFrame(BATTERY_QUERY, "BLE 查询电量");
        ui.postDelayed(() -> askBattery(attempt + 1), 1200);
    }

    private void requestState() {
        probeHits.clear();
        probeGen++;
        sendGetInfo(probeGen, 0);
    }

    /** 整包查询：SPP 优先（BLE 一帧塞不下 31 项），SPP 迟迟不通才退回逐条问。 */
    private void sendGetInfo(int gen, int wait) {
        if (gen != probeGen) return;
        if (sppConnected && sppOut != null) {
            log("发 getInfo 整包查询（" + GET_INFO_CODES.length + " 项）");
            final int before = sppBytes;
            sendSppFrame(getInfoPayload(), "SPP getInfo");
            ui.postDelayed(() -> {
                if (gen != probeGen) return;
                if (ceramics && f8Encap < 0 && sppBytes == before) {
                    probeF8();
                    return;
                }
                if (!ancReported || !codecReported) probeKey(0);
            }, 800);
            return;
        }
        if (wait < 8) {
            ui.postDelayed(() -> sendGetInfo(gen, wait + 1), 1200);
            return;
        }
        log("SPP 迟迟没通，改逐条单字段查询");
        probeStep(0, gen, 0);
    }

    /**
     * step = 当前第几条查询；gen = 本轮探测代号（断开/重连后旧的一轮自动作废）；
     * wait = 已为“等通道就绪”重试了几次。
     */
    private void probeStep(int step, int gen, int wait) {
        if (gen != probeGen) return;
        if (!ready && !(sppConnected && sppOut != null)) {
            // 连接刚起来时通道可能还没就绪，不能直接作废这一轮
            if (wait < 5) {
                ui.postDelayed(() -> probeStep(step, gen, wait + 1), 1200);
            } else {
                log("通道一直没就绪，本轮状态查询放弃");
                updateModeViews();
            }
            return;
        }
        if (step >= PROBES.length) {
            updateModeViews();
            StringBuilder hit = new StringBuilder();
            for (String c : probeHits) {
                if (c.equals("0x0C")) continue; // 电量是固件自己推的，不算查询成功
                hit.append(c).append(' ');
            }
            log(hit.length() == 0
                    ? "逐条探测结束：12 条查询全部只回 ACK，本机固件不支持主动查询状态"
                    : "逐条探测结束：能回的查询命令 = " + hit.toString().trim());
            return;
        }
        if (step == 0 || step == 1 || step == 4) {
            // 整包、0x09、0x2B 这三条最容易被打包丢弃，交给 probeKey 慢节奏单独问
            ui.postDelayed(() -> probeStep(step + 1, gen, 0), 120);
            return;
        }
        byte[] q = PROBES[step];
        String tag = hex(q).replace(" ", "");
        log("第 " + (step + 1) + " 条查询 " + tag);
        if (sppConnected && sppOut != null) sendSppFrame(q, "SPP 查询 " + tag);
        sendBleFrame(q, "BLE 查询 " + tag);
        ui.postDelayed(() -> probeStep(step + 1, gen, 0), 900);
    }

    /** 发送一条 SPP 帧：FF | seq | len | payload | sum(含帧头) | AA（照官方 roselink 协议）。 */
    private boolean sendSppFrame(byte[] payload, String desc) {
        if (!sppConnected || sppOut == null || payload == null || payload.length == 0) return false;
        if (f8Encap >= 0) return writeSpp(buildEncap(f8Encap, payload, sppSeq++ & 0xFF), desc);
        int length = payload.length;
        byte[] frame = new byte[length + 5];
        frame[0] = (byte) 0xFF;
        frame[1] = (byte) (sppSeq++ & 0xFF);
        frame[2] = (byte) length;
        System.arraycopy(payload, 0, frame, 3, length);
        int sum = 0;
        for (int i = 0; i < length + 3; i++) sum += frame[i] & 0xFF;
        frame[length + 3] = (byte) (sum & 0xFF);
        frame[length + 4] = (byte) 0xAA;
        return writeSpp(frame, desc);
    }

    /** 真正往 SPP 通道写一帧（后台串行执行，不阻塞点击线程），不再改动封装 */
    private boolean writeSpp(byte[] frame, String desc) {
        final java.io.OutputStream out = sppOut;
        if (out == null) return false;
        sppWriter.execute(() -> {
            synchronized (sppWriteLock) {
                try {
                    java.io.OutputStream current = sppOut;
                    if (current == null) return;
                    current.write(frame);
                    current.flush();
                    log(desc + "  " + hex(frame));
                } catch (Throwable t) {
                    log("SPP 发送失败：" + t.getClass().getSimpleName());
                }
            }
        });
        return true;
    }

    /**
     * F8 协议族（Ceramics / Agate / Explorer）的外层封装。官方 App 里这一族的收发
     * 是 f8_sender / f8_receiver，与 rs_common 的 FF 帧不是一套，所以先按结构最近的
     * 几种封装试，哪个能换回字节就用哪个。
     */
    private byte[] buildEncap(int encap, byte[] payload, int seq) {
        int n = payload.length;
        byte[] f;
        int sum;
        switch (encap) {
            case 0:                       // F8 | seq | len | payload | sum | AA
                f = new byte[n + 5];
                f[0] = (byte) 0xF8;
                f[1] = (byte) seq;
                f[2] = (byte) n;
                System.arraycopy(payload, 0, f, 3, n);
                sum = 0;
                for (int i = 0; i < n + 3; i++) sum += f[i] & 0xFF;
                f[n + 3] = (byte) (sum & 0xFF);
                f[n + 4] = (byte) 0xAA;
                return f;
            case 1:                       // F8 | len | payload | sum | AA
                f = new byte[n + 4];
                f[0] = (byte) 0xF8;
                f[1] = (byte) n;
                System.arraycopy(payload, 0, f, 2, n);
                sum = 0;
                for (int i = 0; i < n + 2; i++) sum += f[i] & 0xFF;
                f[n + 2] = (byte) (sum & 0xFF);
                f[n + 3] = (byte) 0xAA;
                return f;
            case 2:                       // F8 | len | payload | sum
                f = new byte[n + 3];
                f[0] = (byte) 0xF8;
                f[1] = (byte) n;
                System.arraycopy(payload, 0, f, 2, n);
                sum = 0;
                for (int i = 0; i < n + 2; i++) sum += f[i] & 0xFF;
                f[n + 2] = (byte) (sum & 0xFF);
                return f;
            case 3:                       // F8 | seq | len | payload | AA（无校验）
                f = new byte[n + 4];
                f[0] = (byte) 0xF8;
                f[1] = (byte) seq;
                f[2] = (byte) n;
                System.arraycopy(payload, 0, f, 3, n);
                f[n + 3] = (byte) 0xAA;
                return f;
            case 4:                       // DD | seq | len | payload | sum | AA（换回 BLE 那套头）
                f = new byte[n + 5];
                f[0] = (byte) 0xDD;
                f[1] = (byte) seq;
                f[2] = (byte) n;
                System.arraycopy(payload, 0, f, 3, n);
                sum = 0;
                for (int i = 0; i < n + 3; i++) sum += f[i] & 0xFF;
                f[n + 3] = (byte) (sum & 0xFF);
                f[n + 4] = (byte) 0xAA;
                return f;
            default:                      // 裸命令，不带任何外层
                return payload.clone();
        }
    }

    /** rs_common 的 FF 帧对这台零回包，逐种封装试一条只读查询，能换回字节的就是它的帧格式 */
    private void probeF8() {
        if (!sppConnected || sppOut == null) return;
        log("这台不认 FF 帧，按 F8 协议族试外层封装（只发一条降噪查询，只读）");
        f8Probe(0);
    }

    private void f8Probe(final int idx) {
        if (!sppConnected || sppOut == null || userDisconnect) return;
        if (idx > 5) {
            log("六种外层封装全部零回包：帧格式只能靠抓一次官方 App 的 HCI 日志确定");
            ui.post(() -> {
                if (connectionHintView != null) {
                    connectionHintView.setText("这台用 F8 协议族，帧格式还没确定\n需要抓一次官方 App 的蓝牙日志");
                }
            });
            return;
        }
        final int before = sppBytes;
        byte[] q = PROBES[1];
        writeSpp(buildEncap(idx, q, sppSeq++ & 0xFF), "F8 候选 " + (idx + 1) + " 查询降噪");
        ui.postDelayed(() -> {
            if (sppBytes > before) {
                f8Encap = idx;
                log("F8 候选 " + (idx + 1) + " 有回包，采用这个封装，补发整包查询");
                ui.postDelayed(() -> sendSppFrame(getInfoPayload(), "F8 getInfo 整包"), 500);
                return;
            }
            f8Probe(idx + 1);
        }, 1500);
    }

    private void sppOnBytes(byte[] chunk, int count) {
        sppBytes += count;
        // 原样打印收到的字节：区分“耳机没回”和“回了但拆帧失败”
        byte[] shown = java.util.Arrays.copyOf(chunk, Math.min(count, 48));
        log("SPP RX RAW(" + count + ") " + hex(shown) + (count > 48 ? " …" : ""));
        synchronized (sppBuf) {
            sppBuf.write(chunk, 0, count);
        }
        java.util.List<byte[]> blocks = sppExtractBlocks();
        for (byte[] block : blocks) applyStateFrame(block, true);
    }

    /** 流式拆帧：帧头 FF/DD，len 分段，AA 结尾；返回已完整收到的状态块。 */
    private java.util.List<byte[]> sppExtractBlocks() {
        java.util.List<byte[]> blocks = new java.util.ArrayList<>();
        byte[] data;
        synchronized (sppBuf) { data = sppBuf.toByteArray(); }
        int start = 0;
        int consumed = 0;
        while (start < data.length) {
            int head = data[start] & 0xFF;
            if (head == 0xFF || head == 0xDD || head == 0xF8) {
                int[] frame = sppFrame(data, start);
                if (frame != null) {
                    int bodyEnd = frame[1];
                    int pos = start + 2;
                    while (pos < bodyEnd) {
                        int len = data[pos] & 0xFF;
                        int next = pos + 1 + len;
                        if (len == 0 || next > bodyEnd) break;
                        blocks.add(java.util.Arrays.copyOfRange(data, pos + 1, next));
                        pos = next;
                    }
                    consumed = frame[0];
                    start = frame[0];
                    continue;
                }
                if (sppFramePending(data, start)) { consumed = start; break; }
            }
            start++;
        }
        if (consumed > 0) {
            byte[] remaining = java.util.Arrays.copyOfRange(data, consumed, data.length);
            synchronized (sppBuf) {
                sppBuf.reset();
                sppBuf.write(remaining, 0, remaining.length);
            }
        }
        return blocks;
    }

    /**
     * 拆一帧，返回 {整帧字节数, 载荷结束位置}；返回 null 表示这帧还不完整或不合法。
     * 回包有两种：带校验的 head|seq|len|payload|sum|AA，和不带校验的 head|seq|len|payload|AA。
     * 寒武纪 SPP 回包就是不带校验的那一种，之前按带校验解析，长度总差一字节，全部被判无效。
     */
    private int[] sppFrame(byte[] data, int start) {
        int pos = start + 2;
        while (true) {
            if (pos >= data.length) return null;
            int len = data[pos] & 0xFF;
            if (len == 0) return null;
            int bodyEnd = pos + 1 + len;
            if (bodyEnd >= data.length) return null;
            if ((data[bodyEnd] & 0xFF) == 0xAA) {
                return new int[]{bodyEnd + 1, bodyEnd};
            }
            if (bodyEnd + 1 < data.length && (data[bodyEnd + 1] & 0xFF) == 0xAA) {
                int sum = 0;
                for (int i = start + 2; i < bodyEnd; i++) sum += data[i] & 0xFF;
                int full = (sum + (data[start] & 0xFF) + (data[start + 1] & 0xFF)) & 0xFF;
                int got = data[bodyEnd] & 0xFF;
                if (got == (sum & 0xFF) || got == full) return new int[]{bodyEnd + 2, bodyEnd};
                return null;
            }
            pos = bodyEnd;
        }
    }

    /** 帧头合法但字节还不够一帧：半包，留着等下一次读 */
    private boolean sppFramePending(byte[] data, int start) {
        int pos = start + 2;
        while (pos < data.length) {
            int len = data[pos] & 0xFF;
            if (len == 0) return false;
            int bodyEnd = pos + 1 + len;
            if (bodyEnd >= data.length) return true;
            if ((data[bodyEnd] & 0xFF) == 0xAA) return false;
            if (bodyEnd + 1 >= data.length) return true;
            if ((data[bodyEnd + 1] & 0xFF) == 0xAA) return false;
            pos = bodyEnd;
        }
        return true;
    }

    /** 连接状态胶囊：已连接浅绿底绿字，未连接浅灰底灰字 */
    private void paintStatus(TextView v, boolean on) {
        v.setBackground(roundRect(on ? 0xFFE7F6EC : 0xFFF0F2F6, 30));
        v.setTextColor(on ? GREEN : SUB);
    }

    private void updateModeViews() {
        for (int i = 0; i < modeViews.length; i++) {
            boolean active = i < 4 && selectedMode == ancWireOf(i);
            modeViews[i].setTextColor(active ? INK : 0xFF5A5F67);
            modeViews[i].setTypeface(mediumTypeface, active ? Typeface.BOLD : Typeface.NORMAL);
            modeViews[i].setBackground(active ? frostChip() : null);
            modeViews[i].setElevation(0);
        }
    }

    private void copyLog() {
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            manager.setPrimaryClip(ClipData.newPlainText("耳机中转站 " + VERSION + " 日志", logBuf.toString()));
            connectionHintView.setText("诊断日志已复制");
        } catch (Throwable t) {
            showError(t);
        }
    }

    private void showError(Throwable t) {
        String message = t.getClass().getSimpleName() + ": " + t.getMessage();
        log("异常：" + message);
        ui.post(() -> {
            errView.setVisibility(View.VISIBLE);
            errView.setText(message);
        });
    }

    private String nameOf(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.trim().isEmpty() ? "未命名设备" : name;
        } catch (Throwable t) {
            return "蓝牙设备";
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format("%02X ", b & 0xFF));
        return out.toString().trim();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        rootScroll = scroll;
        scroll.setFillViewport(true);
        // 不要右侧那条系统滚动条
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG_TOP, BG_BOTTOM}));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(34));
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            root.setPadding(dp(16), dp(12) + top, dp(16), dp(34) + bottom);
            return insets;
        });

        // 主页：设备管理（双列设备卡片 + 添加设备）
        statusView = text("未连接", 12, SUB, true);
        statusView.setVisibility(View.GONE);
        deviceNameView = text("", 20, INK, true);
        connectionHintView = text("", 13, SUB, false);
        mainActionView = text("", 14, Color.WHITE, true);

        FrameLayout header = new FrameLayout(this);
        headerTitle = text("我的设备", 26, INK, "sans-serif-medium");
        header.addView(headerTitle, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        headerTitle.setOnClickListener(v -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - debugTapAt > 1500) debugTaps = 0;
            debugTapAt = now;
            if (++debugTaps < 5) return;
            debugTaps = 0;
            if (debugUnlocked) return;
            debugUnlocked = true;
            log("调试菜单已解锁");
        });
        gearView = new ImageView(this);
        gearView.setImageResource(R.drawable.ic_gear);
        gearView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        gearView.setAlpha(0.7f);
        gearView.setOnClickListener(v -> openSettings());
        FrameLayout.LayoutParams gearLp = new FrameLayout.LayoutParams(dp(26), dp(26),
                Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        gearLp.rightMargin = dp(6);
        header.addView(gearView, gearLp);

        backImg = new ImageView(this);
        backImg.setImageResource(R.drawable.ic_return);
        backImg.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        backImg.setVisibility(View.GONE);
        backImg.setOnClickListener(v -> {
            if (gesturePanel != null && gesturePanel.getVisibility() == View.VISIBLE) backFromGestures();
            else if (personalizePanel != null && personalizePanel.getVisibility() == View.VISIBLE) backFromPersonalize();
            else if (settingsPanel != null && settingsPanel.getVisibility() == View.VISIBLE) {
                if (settingsFromControls) showControls();
                else showHome();
            } else showHome();
        });
        FrameLayout.LayoutParams returnLp = new FrameLayout.LayoutParams(dp(26), dp(26),
                Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        returnLp.rightMargin = dp(6);
        header.addView(backImg, returnLp);
        LinearLayout.LayoutParams headerLp = matchWrap();
        headerLp.setMargins(dp(2), dp(8), dp(2), dp(14));
        root.addView(header, headerLp);

        errView = text("", 12, 0xFF6E727A, false);
        errView.setPadding(dp(12), dp(10), dp(12), dp(10));
        errView.setBackground(roundRect(0xFFFFFFFF, 16));
        errView.setVisibility(View.GONE);
        root.addView(errView);

        homeScreen = new LinearLayout(this);
        homeScreen.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeScreen, matchWrap());
        homeGrid = new LinearLayout(this);
        homeGrid.setOrientation(LinearLayout.VERTICAL);
        homeScreen.addView(homeGrid, matchWrap());
        TextView addDevice = action("添加设备", false, v -> openDevicePanel());
        addDevice.setBackground(glass(0xFF32363E, 0xFF15171B, 0x33FFFFFF, 26));
        addDevice.setTextColor(Color.WHITE);
        addDevice.setTextSize(15);
        LinearLayout.LayoutParams addLp = matchWrap();
        addLp.setMargins(dp(24), dp(18), dp(24), dp(18));
        homeScreen.addView(addDevice, addLp);

        // 保留原有容器，但默认不展开；已连接设备详情仍在原控制卡
        connectCard = new LinearLayout(this);
        connectCard.setOrientation(LinearLayout.VERTICAL);
        connectCard.setVisibility(View.GONE);
        root.addView(connectCard);

        // 控制页头图，未连接不在这里展示
        FrameLayout heroCard = new FrameLayout(this);
        heroCard.setBackgroundColor(Color.TRANSPARENT);
        heroBlurView = new ImageView(this);
        heroBlurView.setImageResource(R.drawable.hero_case_blur);
        heroSharpView = new ImageView(this);
        heroSharpView.setImageResource(R.drawable.hero_case);
        heroSharpView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // 纯耳机图，不加任何投影
        heroCard.addView(heroSharpView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(212)));
        heroUnknownView = text("", 46, 0x401D2029, true);
        root.addView(heroCard, matchWrap());
        heroCard.setVisibility(View.GONE);
        controlsHero = heroCard;

        controlsCard = new LinearLayout(this);
        controlsCard.setOrientation(LinearLayout.VERTICAL);
        controlsCard.setVisibility(View.GONE);

        // ========== 设备卡：名称 + 连接状态 + 电量 ==========
        LinearLayout deviceCard = card();
        deviceCard.setPadding(dp(20), dp(13), dp(20), dp(4));
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        ctrlDeviceName = text("StarJoy Ultra", 16, INK, "sans-serif-medium");
        nameRow.addView(ctrlDeviceName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ctrlStatus = text("未连接", 11, SUB, false);
        ctrlStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ctrlStatus.setPadding(dp(8), dp(3), dp(8), dp(3));
        paintStatus(ctrlStatus, false);
        nameRow.addView(ctrlStatus);
        deviceCard.addView(nameRow);

        ctrlFw = text("", 12, 0xFF8B9099, false);
        ctrlFw.setVisibility(View.GONE);
        LinearLayout.LayoutParams fwLp = matchWrap();
        fwLp.setMargins(0, dp(2), 0, 0);
        deviceCard.addView(ctrlFw, fwLp);

        LinearLayout batteryRow = new LinearLayout(this);
        batteryRow.setOrientation(LinearLayout.HORIZONTAL);
        batteryRow.setPadding(0, dp(6), 0, 0);
        String[] names = {"左耳 L", "右耳 R", "充电仓"};
        for (int i = 0; i < 3; i++) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(0, dp(3), dp(12), 0);
            if (i == 2) {
                LinearLayout caseLabel = new LinearLayout(this);
                caseLabel.setOrientation(LinearLayout.HORIZONTAL);
                caseLabel.setGravity(Gravity.CENTER_VERTICAL);
                batteryLabels[i] = text(names[i], 11, 0xFF8B9099, false);
                caseLabel.addView(batteryLabels[i]);
                TextView ask = text("?", 10, 0xFF8B9099, true);
                ask.setGravity(Gravity.CENTER);
                ask.setBackground(roundRect(0xFFF0F2F6, 50));
                LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(dp(15), dp(15));
                askLp.setMargins(dp(4), 0, 0, 0);
                ask.setOnClickListener(v -> showCaseHint());
                caseLabel.addView(ask, askLp);
                item.addView(caseLabel);
            } else {
                batteryLabels[i] = text(names[i], 11, 0xFF8B9099, false);
                item.addView(batteryLabels[i]);
            }
            batteryText[i] = text("—", 22f, INK, "sans-serif-light");
            batteryText[i].setIncludeFontPadding(false);
            batteryText[i].setPadding(0, dp(1), 0, dp(2));
            item.addView(batteryText[i]);
            // 数字下面一条极细圆角电量条，和弹窗卡片同款，让电量"有形状可看"
            BatteryBar bar = new BatteryBar(this);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
            barLp.topMargin = dp(4);
            item.addView(bar, barLp);
            batteryBars[i] = bar;
            batteryItems[i] = item;
            batteryRow.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        deviceCard.addView(batteryRow);

        batteryNote = text("耳机在仓充电，显示为估算满电，取出后会回落到实际电量", 11, 0xFF8B9099, false);
        batteryNote.setLineSpacing(0, 1.2f);
        batteryNote.setPadding(0, dp(10), 0, 0);
        batteryNote.setVisibility(View.GONE);
        deviceCard.addView(batteryNote);

        View dDivider = new View(this);
        dDivider.setBackgroundColor(0xFFF0F2F6);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dLp.setMargins(0, dp(6), 0, 0);
        deviceCard.addView(dDivider, dLp);
        TextView disconnect = text("断开当前耳机", 14, 0xFF767B84, false);
        disconnect.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        disconnect.setGravity(Gravity.CENTER);
        disconnect.setPadding(0, dp(9), 0, dp(2));
        disconnect.setOnClickListener(v -> {
            userDisconnect = true;
            target = null;
            linkWatching = false;
            ui.removeCallbacks(linkWatch);
            closeGatt();
            showHome();
            resetBattery();
            if (ctrlStatus != null) {
                ctrlStatus.setText("未连接");
                paintStatus(ctrlStatus, false);
            }
            if (ctrlFw != null) ctrlFw.setVisibility(View.GONE);
            log("用户主动断开");
        });
        deviceCard.addView(disconnect, matchWrap());
        controlsCard.addView(deviceCard, cardLp());

        // ========== 噪声控制：磨砂毛玻璃分段条 ==========
        LinearLayout ancCard = card();
        LinearLayout ancHead = new LinearLayout(this);
        ancHead.setOrientation(LinearLayout.HORIZONTAL);
        ancHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView ancLabel = text("噪声控制", 12, 0xFF8B9099, false);
        ancHead.addView(ancLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ancCard.addView(ancHead);
        LinearLayout modeGroup = new LinearLayout(this);
        modeGroup.setOrientation(LinearLayout.HORIZONTAL);
        modeGroup.setGravity(Gravity.CENTER_VERTICAL);
        modeGroup.setPadding(dp(5), dp(5), dp(5), dp(5));
        modeGroup.setBackground(frostTrack());
        LinearLayout.LayoutParams modeLp = matchWrap();
        modeLp.setMargins(0, dp(12), 0, 0);
        for (int i = 0; i < 4; i++) {
            final int ui = i;
            TextView seg = text(modeLabels()[i], 13, 0xFF5A5F67, false);
            seg.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            seg.setGravity(Gravity.CENTER);
            seg.setOnClickListener(v -> setAncMode(ancWireOf(ui)));
            LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(0, dp(44), 1);
            segLp.setMargins(dp(3), 0, dp(3), 0);
            modeViews[i] = seg;
            modeGroup.addView(seg, segLp);
        }
        ancCard.addView(modeGroup, modeLp);
        updateModeViews();
        controlsCard.addView(ancCard, cardLp());

        // ========== 音效调节 ==========
        LinearLayout eqCard = card();
        eqCard.addView(sectionLabel("音效调节"));
        LinearLayout eqTrack = new LinearLayout(this);
        eqTrack.setOrientation(LinearLayout.HORIZONTAL);
        eqTrack.setGravity(Gravity.CENTER_VERTICAL);
        eqTrack.setPadding(dp(5), dp(5), dp(5), dp(5));
        eqTrack.setBackground(frostTrack());
        LinearLayout.LayoutParams eqTrackLp = matchWrap();
        eqTrackLp.setMargins(0, dp(4), 0, 0);
        for (int i = 0; i < 4; i++) {
            TextView chip = text(eqNames[i][0] + "\n" + eqNames[i][1], 11, 0xFF5A5F67, false);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setLineSpacing(dp(3), 1f);
            final int uiIndex = i;
            chip.setOnClickListener(v -> setEqMode(uiIndex));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, dp(44), 1);
            chipLp.setMargins(dp(3), 0, dp(3), 0);
            eqViews[i] = chip;
            eqTrack.addView(chip, chipLp);
        }
        eqCard.addView(eqTrack, eqTrackLp);
        updateEqViews();
        controlsCard.addView(eqCard, cardLp());

        // ========== 开关：游戏 / 双设备 / 触摸控制 ==========
        LinearLayout switchCard = card();
        switchCard.setPadding(dp(20), dp(6), dp(20), dp(6));
        LinearLayout gameRow = switchRow("游戏模式", v -> setGameMode(!gameOn));
        gameToggle = (ToggleView) gameRow.getChildAt(1);
        switchCard.addView(gameRow, matchWrap());
        switchCard.addView(hairLine(dp(2), dp(2)));
        LinearLayout dualRow = switchRow("双设备连接", v -> setMultipoint(!dualOn));
        dualToggle = (ToggleView) dualRow.getChildAt(1);
        switchCard.addView(dualRow, matchWrap());
        switchCard.addView(hairLine(dp(2), dp(2)));
        LinearLayout touchRow = switchRow("触摸控制", v -> setTouchControl(!touchOn));
        touchToggle = (ToggleView) touchRow.getChildAt(1);
        switchCard.addView(touchRow, matchWrap());
        switchCard.addView(hairLine(dp(2), dp(2)));
        switchCard.addView(linkRow("触摸手势", v -> openGestures()), matchWrap());
        switchCard.addView(hairLine(dp(2), dp(2)));
        switchCard.addView(linkRow("个性化设置", v -> openPersonalize()), matchWrap());

        // ========== 高品质音频 / 提示音等级 / 听力保护 ==========
        LinearLayout soundCard = card();
        soundCard.setPadding(dp(20), dp(8), dp(20), dp(18));
        // StarJoy Ultra 只支持 AAC / LDAC，没有 LHDC 和 LC3，选项固定两项
        codecWire.clear();
        codecWire.add(0);
        codecWire.add(1);
        if (codecWireValue > 1) codecWireValue = 0;
        codecTrack = new LinearLayout(this);
        codecTrack.setOrientation(LinearLayout.HORIZONTAL);
        codecTrack.setGravity(Gravity.CENTER_VERTICAL);
        codecTrack.setPadding(dp(5), dp(5), dp(5), dp(5));
        codecTrack.setBackground(frostTrack());
        buildCodecTrack();
        addTrack(soundCard, "高品质音频", codecTrack);
        addTrack(soundCard, "提示音等级",
                buildTrack(PROMPT_NAMES, promptViews, promptIdx, 11, this::setPromptLevel));
        controlsCard.addView(soundCard, cardLp());
        controlsCard.addView(switchCard, cardLp());

        // ========== 查找设备 ==========
        // 头戴没有查找定位功能：官方寒武纪页也没有这一栏，直接不建
        if (!overEar) {
            LinearLayout findCard = card();
            findCard.setPadding(dp(20), dp(8), dp(20), dp(18));
            addTrack(findCard, "查找设备",
                    buildTrack(FIND_NAMES, findViews, -1, 11, this::findEar));
            controlsCard.addView(findCard, cardLp());
        }

        root.addView(controlsCard, cardLp());

        devicePanel = card();
        devicePanel.setVisibility(View.GONE);
        devicePanel.addView(sectionLabel("扫描发现"));
        scanContainer = new LinearLayout(this);
        scanContainer.setOrientation(LinearLayout.VERTICAL);
        devicePanel.addView(scanContainer);

        LinearLayout.LayoutParams bondedLabelLp = matchWrap();
        bondedLabelLp.setMargins(0, dp(14), 0, 0);
        devicePanel.addView(sectionLabel("已配对设备"), bondedLabelLp);
        bondedContainer = new LinearLayout(this);
        bondedContainer.setOrientation(LinearLayout.VERTICAL);
        devicePanel.addView(bondedContainer);

        root.addView(devicePanel, cardLp());

        settingsPanel = new LinearLayout(this);
        settingsPanel.setOrientation(LinearLayout.VERTICAL);
        settingsPanel.setVisibility(View.GONE);
        root.addView(settingsPanel, matchWrap());

        LinearLayout infoCard = card();
        infoCard.setPadding(dp(20), dp(16), dp(20), dp(16));
        infoCard.addView(sectionLabel("设备信息"));
        infoFw = text(fwVersion.isEmpty() ? "未读取" : fwVersion, 15, INK, false);
        LinearLayout.LayoutParams fwInfoLp = matchWrap();
        fwInfoLp.setMargins(0, dp(6), 0, 0);
        infoCard.addView(infoFw, fwInfoLp);
        TextView fwHint = text("当前固件版本 · 连接耳机后自动读取", 11, 0xFF9AA0A8, false);
        fwHint.setPadding(0, dp(2), 0, 0);
        infoCard.addView(fwHint);
        settingsPanel.addView(infoCard, cardLp());

        LinearLayout logCard = card();
        logCardView = logCard;
        logCard.setVisibility(View.GONE);
        logCard.addView(sectionLabel("诊断日志 · " + VERSION));
        LinearLayout logActions = new LinearLayout(this);
        logActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView copy = action("复制全部日志", false, v -> copyLog());
        TextView clear = action("清空", false, v -> {
            logBuf.setLength(0);
            logView.setText("");
            log("日志已清空  " + VERSION);
        });
        logActions.addView(copy, new LinearLayout.LayoutParams(0, dp(42), 1));
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(dp(84), dp(42));
        clearLp.setMargins(dp(8), 0, 0, 0);
        logActions.addView(clear, clearLp);
        logCard.addView(logActions);
        logView = text("", 10, 0xFF6E727A, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(0, dp(12), 0, 0);
        logCard.addView(logView);
        settingsPanel.addView(logCard, cardLp());


        buildGesturePanel(root);
        buildPersonalizePanel(root);

        scroll.addView(root);
        setContentView(scroll);
    }

    /** 右侧带 › 的可点击行：触摸手势入口 */
    private LinearLayout linkRow(String label, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(2), dp(8), dp(2), dp(8));
        TextView name = text(label, 15, INK, false);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView arrow = text("›", 20, 0xFFB4B9C1, false);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow);
        row.setOnClickListener(listener);
        return row;
    }

    /** 触摸手势页：左耳/右耳分段 + 单击/双击/三击/长按四行（值来自耳机 0x01 回包） */
    private void buildGesturePanel(LinearLayout root) {
        gesturePanel = card();
        gesturePanel.setVisibility(View.GONE);
        gesturePanel.setPadding(dp(20), dp(18), dp(20), dp(14));
        gesturePanel.addView(sectionLabel("左耳 / 右耳"));

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setGravity(Gravity.CENTER_VERTICAL);
        seg.setPadding(dp(5), dp(5), dp(5), dp(5));
        seg.setBackground(frostTrack());
        String[] ears = {"左耳", "右耳"};
        for (int i = 0; i < 2; i++) {
            TextView chip = text(ears[i], 14, 0xFF5A5F67, false);
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            final int idx = i;
            chip.setOnClickListener(v -> {
                gestureEar = idx;
                refreshGestureRows();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.setMargins(dp(3), 0, dp(3), 0);
            earSegViews[i] = chip;
            seg.addView(chip, lp);
        }
        LinearLayout.LayoutParams segLp = matchWrap();
        segLp.setMargins(0, dp(2), 0, dp(6));
        gesturePanel.addView(seg, segLp);

        for (int i = 0; i < 4; i++) {
            final int tapIndex = i;
            if (i > 0) {
                View gap = hairLine(dp(2), dp(2));
                gesturePanel.addView(gap);
                if (i == 3) gestureHoldGap = gap;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(56));
            row.setPadding(dp(2), dp(6), dp(2), dp(6));
            TextView name = text(TAP_NAMES[i], 15, INK, false);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView val = text("读取中…", 13, 0xFF9AA0A8, false);
            gestureValueViews[i] = val;
            row.addView(val);
            TextView arrow = text("›", 20, 0xFFB4B9C1, false);
            arrow.setPadding(dp(10), 0, 0, 0);
            row.addView(arrow);
            row.setOnClickListener(v -> showActionPicker(tapIndex));
            gesturePanel.addView(row, matchWrap());
            if (i == 3) gestureHoldRow = row;
        }
        refreshGestureRows();
        root.addView(gesturePanel, cardLp());
    }

    /** 耳机个性化设置：只读信息页（昵称 / MAC） */
    private void buildPersonalizePanel(LinearLayout root) {
        personalizePanel = card();
        personalizePanel.setVisibility(View.GONE);
        personalizePanel.setPadding(dp(20), dp(18), dp(20), dp(12));
        personalizePanel.addView(sectionLabel("个性选项"));

        infoName = addInfoRow(personalizePanel, "耳机昵称", "—", false);
        personalizePanel.addView(hairLine(dp(4), dp(4)));
        infoMac = addInfoRow(personalizePanel, "MAC 地址", "—", true);
        personalizePanel.addView(hairLine(dp(4), dp(4)));
        LinearLayout lidRow = switchRow("开盖弹窗", v -> setLidPopup(!lidPopupOn));
        lidPopupToggle = (ToggleView) lidRow.getChildAt(1);
        lidPopupToggle.setChecked(lidPopupOn);
        personalizePanel.addView(lidRow, matchWrap());
        personalizePanel.addView(hairLine(dp(4), dp(4)));

        lidModeViews = new TextView[LID_MODE_NAMES.length];
        addTrack(personalizePanel, "弹出时机",
                buildTrack(LID_MODE_NAMES, lidModeViews, lidMode, 13, this::setLidMode));
        personalizePanel.addView(hairLine(dp(4), dp(8)));

        LinearLayout bgRow = new LinearLayout(this);
        bgRow.setOrientation(LinearLayout.HORIZONTAL);
        bgRow.setGravity(Gravity.CENTER_VERTICAL);
        bgRow.setPadding(0, dp(12), 0, dp(12));
        bgRow.addView(text("弹窗背景图", 14, 0xFF14161A, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        lidBgValue = text("", 12, 0xFF8A9099, false);
        bgRow.addView(lidBgValue);
        refreshLidBgLabel();
        bgRow.setOnClickListener(v -> editLidBg());
        bgRow.setOnLongClickListener(v -> {
            clearLidBg();
            return true;
        });
        personalizePanel.addView(bgRow, matchWrap());
        root.addView(personalizePanel, cardLp());

        lookCard = card();
        lookCard.setVisibility(View.GONE);
        lookCard.setPadding(dp(20), dp(18), dp(20), dp(16));
        lookCard.addView(sectionLabel("外观"));

        lookMatViews = new TextView[LOOK_MAT_NAMES.length];
        addTrack(lookCard, "卡片材质",
                buildTrack(LOOK_MAT_NAMES, lookMatViews, cardMat, 12, this::setCardMat));
        lookRadiusViews = new TextView[LOOK_RADIUS_NAMES.length];
        addTrack(lookCard, "卡片圆角",
                buildTrack(LOOK_RADIUS_NAMES, lookRadiusViews, cardRadiusIdx, 12, this::setCardRadius));
        lookGapViews = new TextView[LOOK_GAP_NAMES.length];
        addTrack(lookCard, "卡片间距",
                buildTrack(LOOK_GAP_NAMES, lookGapViews, cardGapIdx, 12, this::setCardGap));

        TextView lookReset = action("恢复默认外观", false, v -> resetAppearance());
        LinearLayout.LayoutParams lookResetLp = matchWrap();
        lookResetLp.setMargins(0, dp(14), 0, 0);
        lookCard.addView(lookReset, lookResetLp);
        root.addView(lookCard, cardLp());
    }

    private void hidePersonalize() {
        if (personalizePanel != null) personalizePanel.setVisibility(View.GONE);
        if (lookCard != null) lookCard.setVisibility(View.GONE);
    }

    private void setLidMode(int mode) {
        lidMode = mode;
        prefs.edit().putInt(KEY_LID_MODE, mode).apply();
        if (lidModeViews != null) paintTrack(lidModeViews, mode);
        String desc = mode == 0 ? "耳机开盖回连时弹" : "把耳机从仓里拿出来时弹";
        log("弹窗时机改成：" + desc);
        Toast.makeText(this, desc, Toast.LENGTH_SHORT).show();
    }

    private void setLidPopup(boolean on) {
        lidPopupOn = on;
        prefs.edit().putBoolean(KEY_LID_POPUP, on).apply();
        if (lidPopupToggle != null) lidPopupToggle.setChecked(on);
        if (on) {
            if (!LidPopupOverlay.canShow(this)) {
                log("开盖弹窗需要悬浮窗权限，正在跳转授权");
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Throwable t2) {
                        showError(t2);
                    }
                }
            } else {
                log("开盖弹窗已开启：耳机开盖回连时在桌面弹电量卡片");
                // 当场试弹一次：能看见卡片说明悬浮窗权限和渲染都没问题，
                // 看不见就是权限/系统拦截，不用等开盖再猜
                String testName = target != null ? nameOf(target) : "";
                int tl = lastRealL, tr = lastRealR, tb = 0;
                if (target != null) {
                    String cached = prefs.getString(KEY_BATT_PREFIX + target.getAddress(), "");
                    String[] p = cached.split(",");
                    if (p.length >= 3) {
                        try {
                            tb = Integer.parseInt(p[2]);
                            if (tl <= 0) tl = Integer.parseInt(p[0]);
                            if (tr <= 0) tr = Integer.parseInt(p[1]);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                LidPopupOverlay.showTest(this, testName, tl, tr, tb);
            }
        } else {
            stopService(new Intent(this, LidPopupService.class));
            LidPopupOverlay.dismiss();
            log("开盖弹窗已关闭");
        }
    }

    /** 弹窗背景图：选一张图铺在卡片里，选完压成 jpg 存到应用私有目录 */
    private void pickLidBg() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_LID_BG);
        } catch (Throwable t) {
            showError(t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_LID_BG || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        saveLidBg(uri);
    }

    private void saveLidBg(Uri uri) {
        new Thread(() -> {
            try {
                BitmapFactory.Options probe = new BitmapFactory.Options();
                probe.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, probe);
                }
                int sample = 1;
                while (probe.outWidth / sample > 1440) sample *= 2;

                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                Bitmap bmp;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(in, null, opts);
                }
                if (bmp == null) return;

                File file = new File(getFilesDir(), "lid_bg.jpg");
                try (FileOutputStream out = new FileOutputStream(file)) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, out);
                }
                bmp.recycle();
                prefs.edit().putString(KEY_LID_BG, file.getAbsolutePath()).apply();
                LidPopupOverlay.resetBackground();
                ui.post(() -> {
                    refreshLidBgLabel();
                    log("弹窗背景图已更新");
                    // 选完图直接进调整页，省得用户再回来点一次
                    editLidBg();
                });
            } catch (Throwable t) {
                ui.post(() -> showError(t));
            }
        }, "lid-bg").start();
    }

    private void clearLidBg() {
        prefs.edit().remove(KEY_LID_BG).apply();
        new File(getFilesDir(), "lid_bg.jpg").delete();
        LidPopupOverlay.resetBackground();
        refreshLidBgLabel();
        log("弹窗背景图已清除");
        Toast.makeText(this, "已清除弹窗背景图", Toast.LENGTH_SHORT).show();
    }

    private void refreshLidBgLabel() {
        if (lidBgValue == null) return;
        String path = prefs.getString(KEY_LID_BG, "");
        lidBgValue.setText(path != null && !path.isEmpty() ? "已设置 · 可调整" : "选择");
    }

    /** 点背景图这一行：没图先去选图，有图直接进位置/缩放调整 */
    private void editLidBg() {
        String path = prefs.getString(KEY_LID_BG, "");
        if (path == null || path.isEmpty()) {
            pickLidBg();
            return;
        }
        File file = new File(path);
        if (!file.exists()) {
            pickLidBg();
            return;
        }
        Bitmap bmp = null;
        try {
            bmp = BitmapFactory.decodeFile(path);
        } catch (Throwable ignored) {
        }
        if (bmp == null) {
            pickLidBg();
            return;
        }
        showBgAdjust(bmp);
    }

    /**
     * 背景图位置/缩放调整：预览框和桌面卡片同宽同高，拖动移动、双指缩放、右下角实时对照。
     * 位置和缩放按比例存，换机型/分辨率也不会跑偏。
     */
    private void showBgAdjust(final Bitmap src) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(16), dp(16), dp(14));
        applyCardStyle(panel);

        panel.addView(text("调整弹窗背景", 16, INK, true));
        TextView hint = text("单指拖动移动，双指缩放；卡片里的白纱会一并叠上，所见即所得", 12, 0xFF8A9099, false);
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.setMargins(0, dp(6), 0, dp(12));
        panel.addView(hint, hintLp);

        final FrameLayout preview = new FrameLayout(this);
        GradientDrawable frameBg = new GradientDrawable();
        frameBg.setColor(0xFFEDEFF3);
        frameBg.setCornerRadius(dp(34));
        preview.setBackground(frameBg);
        preview.setClipToOutline(true);

        final ImageView bgView = new ImageView(this);
        bgView.setScaleType(ImageView.ScaleType.MATRIX);
        bgView.setImageBitmap(src);
        preview.addView(bgView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        View veil = new View(this);
        veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x9CFFFFFF, 0xA8FFFFFF, 0xB4FFFFFF}));
        preview.addView(veil, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        panel.addView(preview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(100)));

        final float[] adj = LidPopupOverlay.bgAdjust(this);
        final float[] st = {adj[0] < 1f ? 1f : adj[0], adj[1], adj[2]};

        final Runnable apply = new Runnable() {
            @Override
            public void run() {
                int w = preview.getWidth();
                int h = preview.getHeight();
                if (w <= 0 || h <= 0 || src.getWidth() <= 0 || src.getHeight() <= 0) return;
                // 先把偏移夹到"图刚好盖住卡片"的范围里，拖到头就停住，不会粘手
                float cover = Math.max((float) w / src.getWidth(), (float) h / src.getHeight()) * st[0];
                float maxX = Math.max(0f, (src.getWidth() * cover - w) / 2f) / w;
                float maxY = Math.max(0f, (src.getHeight() * cover - h) / 2f) / h;
                st[1] = Math.max(-maxX, Math.min(maxX, st[1]));
                st[2] = Math.max(-maxY, Math.min(maxY, st[2]));
                bgView.setImageMatrix(LidPopupOverlay.bgMatrix(src, w, h, st[0], st[1], st[2]));
            }
        };
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> apply.run());

        final float[] last = new float[2];
        final android.view.ScaleGestureDetector scaleDetector = new android.view.ScaleGestureDetector(this,
                new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(android.view.ScaleGestureDetector detector) {
                        st[0] = Math.max(1f, Math.min(3.5f, st[0] * detector.getScaleFactor()));
                        apply.run();
                        return true;
                    }
                });
        preview.setOnTouchListener((v, e) -> {
            scaleDetector.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    last[0] = e.getX();
                    last[1] = e.getY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                        int w = Math.max(1, preview.getWidth());
                        int h = Math.max(1, preview.getHeight());
                        st[1] += (e.getX() - last[0]) / w;
                        st[2] += (e.getY() - last[1]) / h;
                        last[0] = e.getX();
                        last[1] = e.getY();
                        apply.run();
                    }
                    break;
                default:
                    break;
            }
            return true;
        });

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnsLp = matchWrap();
        btnsLp.setMargins(0, dp(16), 0, 0);
        TextView replace = action("换一张", false, v -> {
            dialog.dismiss();
            pickLidBg();
        });
        TextView reset = action("复位", false, v -> {
            st[0] = 1f;
            st[1] = 0f;
            st[2] = 0f;
            apply.run();
        });
        TextView remove = action("恢复默认", false, v -> {
            dialog.dismiss();
            clearLidBg();
        });
        TextView done = action("完成", true, v -> {
            prefs.edit()
                    .putFloat(LidPopupOverlay.KEY_BG_SCALE, st[0])
                    .putFloat(LidPopupOverlay.KEY_BG_TX, st[1])
                    .putFloat(LidPopupOverlay.KEY_BG_TY, st[2])
                    .apply();
            LidPopupOverlay.resetBackground();
            refreshLidBgLabel();
            log("弹窗背景图已调整：缩放 " + String.format("%.2f", st[0])
                    + " 偏移 " + String.format("%.2f", st[1]) + "," + String.format("%.2f", st[2]));
            dialog.dismiss();
        });
        LinearLayout.LayoutParams one = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        one.setMargins(dp(2), 0, dp(2), 0);
        btns.addView(replace, one);
        LinearLayout.LayoutParams two = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        two.setMargins(dp(2), 0, dp(2), 0);
        btns.addView(reset, two);
        LinearLayout.LayoutParams three = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        three.setMargins(dp(2), 0, dp(2), 0);
        btns.addView(remove, three);
        LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        doneLp.setMargins(dp(2), 0, 0, 0);
        btns.addView(done, doneLp);
        panel.addView(btns, btnsLp);

        dialog.setContentView(panel);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0x00000000));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.CENTER);
            win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.35f);
        }
        dialog.setOnDismissListener(d -> {
            if (!src.isRecycled()) src.recycle();
        });
        dialog.show();
    }

    private void setCardMat(int index) {
        if (index < 0 || index >= LOOK_MAT_NAMES.length) return;
        cardMat = index;
        prefs.edit().putInt(KEY_CARD_MAT, index).apply();
        paintTrack(lookMatViews, index);
        applyAppearance();
        log("卡片材质 " + LOOK_MAT_NAMES[index]);
    }

    private void setCardRadius(int index) {
        if (index < 0 || index >= LOOK_RADIUS_NAMES.length) return;
        cardRadiusIdx = index;
        prefs.edit().putInt(KEY_CARD_RADIUS, index).apply();
        paintTrack(lookRadiusViews, index);
        applyAppearance();
        log("卡片圆角 " + LOOK_RADIUS_NAMES[index] + "（" + cardRadiusDp() + "dp）");
    }

    private void setCardGap(int index) {
        if (index < 0 || index >= LOOK_GAP_NAMES.length) return;
        cardGapIdx = index;
        prefs.edit().putInt(KEY_CARD_GAP, index).apply();
        paintTrack(lookGapViews, index);
        applyAppearance();
        log("卡片间距 " + LOOK_GAP_NAMES[index] + "（" + cardGapDp() + "dp）");
    }

    private void resetAppearance() {
        cardMat = 1;
        cardRadiusIdx = 1;
        cardGapIdx = 1;
        prefs.edit()
                .putInt(KEY_CARD_MAT, cardMat)
                .putInt(KEY_CARD_RADIUS, cardRadiusIdx)
                .putInt(KEY_CARD_GAP, cardGapIdx).apply();
        paintTrack(lookMatViews, cardMat);
        paintTrack(lookRadiusViews, cardRadiusIdx);
        paintTrack(lookGapViews, cardGapIdx);
        applyAppearance();
        log("外观已恢复默认");
    }

    private TextView addInfoRow(LinearLayout parent, String label, String value, boolean mono) {
        if (!mono) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(2), dp(6), dp(2), dp(6));
            TextView head = text(label, 15, INK, false);
            head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            row.addView(head);
            TextView sub = text(value, 13, 0xFF9AA0A8, false);
            sub.setPadding(0, dp(3), 0, 0);
            row.addView(sub);
            parent.addView(row, matchWrap());
            return sub;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(2), dp(6), dp(2), dp(6));
        TextView head = text(label, 15, INK, false);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(head);
        TextView sub = text(value, 13, 0xFF9AA0A8, false);
        sub.setPadding(0, dp(3), 0, 0);
        row.addView(sub);
        parent.addView(row, matchWrap());
        return sub;
    }

    private void openPersonalize() {
        if (personalizePanel == null) return;
        personalizePanel.setVisibility(View.VISIBLE);
        if (lookCard != null) lookCard.setVisibility(View.VISIBLE);
        if (controlsCard != null) controlsCard.setVisibility(View.GONE);
        if (controlsHero != null) controlsHero.setVisibility(View.GONE);
        if (homeScreen != null) homeScreen.setVisibility(View.GONE);
        if (settingsPanel != null) settingsPanel.setVisibility(View.GONE);
        if (gesturePanel != null) gesturePanel.setVisibility(View.GONE);
        if (devicePanel != null) devicePanel.setVisibility(View.GONE);
        syncBackButton();
        refreshPersonalize();
    }

    private void backFromPersonalize() {
        hidePersonalize();
        showControls();
    }

    private void refreshPersonalize() {
        if (infoName != null) {
            infoName.setText(target == null ? "—" : nameOf(target));
        }
        if (infoMac != null) {
            infoMac.setText(target == null ? "—" : target.getAddress().toUpperCase());
        }
    }

    private static int gestureIndexOf(int key) {
        if (key >= 1 && key <= 4) return key - 1;
        if (key >= 0x11 && key <= 0x14) return 4 + (key - 0x11);
        return -1;
    }

    private void openGestures() {
        if (gesturePanel == null) return;
        gesturePanel.setVisibility(View.VISIBLE);
        if (controlsCard != null) controlsCard.setVisibility(View.GONE);
        if (controlsHero != null) controlsHero.setVisibility(View.GONE);
        if (homeScreen != null) homeScreen.setVisibility(View.GONE);
        if (settingsPanel != null) settingsPanel.setVisibility(View.GONE);
        if (devicePanel != null) devicePanel.setVisibility(View.GONE);
        hidePersonalize();
        syncBackButton();
        refreshGestureRows();
    }

    private void backFromGestures() {
        if (gesturePanel != null) gesturePanel.setVisibility(View.GONE);
        showControls();
    }

    /** 换机型后按该机型官方默认重排手势表；用户手动改过就不动 */
    private void applyGestureDefaults() {
        if (gestureEdited) return;
        System.arraycopy(overEar ? GESTURE_DEFAULT_OVER : GESTURE_DEFAULT_TWS,
                0, gestureActions, 0, gestureActions.length);
        int hold = overEar ? View.GONE : View.VISIBLE;
        if (gestureHoldRow != null) gestureHoldRow.setVisibility(hold);
        if (gestureHoldGap != null) gestureHoldGap.setVisibility(hold);
        if (gesturePanel != null) refreshGestureRows();
    }

    private void refreshGestureRows() {
        if (earSegViews[0] != null) paintTrack(earSegViews, gestureEar);
        for (int i = 0; i < 4; i++) {
            TextView view = gestureValueViews[i];
            if (view == null) continue;
            int action = gestureActions[gestureEar * 4 + i];
            if (action >= 0 && action < ACTION_NAMES.length) {
                view.setText(ACTION_NAMES[action]);
                view.setTextColor(0xFF7A8089);
            } else {
                view.setText("读取中…");
                view.setTextColor(0xFF9AA0A8);
            }
        }
    }

    /** 底部动作表：无作用 / 播放暂停 / 上一曲 / 下一曲 / 音量± / 游戏 / 语音助手 / 切换降噪 */
    private void showActionPicker(int tapIndex) {
        final int abs = gestureEar * 4 + tapIndex;
        final Dialog dialog = new Dialog(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(12));
        box.setBackground(glass(0xFFFFFFFF, 0xFFF7F8FA, 0xE6FFFFFF, 26));

        TextView title = text((gestureEar == 0 ? "左耳" : "右耳") + TAP_NAMES[tapIndex] + "设置", 16, INK, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = matchWrap();
        titleLp.setMargins(0, dp(4), 0, dp(12));
        box.addView(title, titleLp);

        int current = gestureActions[abs];
        for (int a = 0; a < ACTION_NAMES.length; a++) {
            final int action = a;
            boolean active = a == current;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(46));
            row.setPadding(dp(2), dp(4), dp(2), dp(4));
            TextView name = text(ACTION_NAMES[a], 15, active ? INK : 0xFF5A5F67, false);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView dot = text(active ? "●" : "○", 15, active ? INK : 0xFFC4C9D0, false);
            row.addView(dot);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                setGestureAction(abs, action);
            });
            box.addView(row, matchWrap());
        }

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(box);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    /** 写一项手势动作：0x01 + 手势号(1..8) + 动作号(0..8)，随后主动查一次确认 */
    private void setGestureAction(int abs, int action) {
        if (!canSend()) {
            log("耳机未连接，手势设置未下发");
            return;
        }
        gestureActions[abs] = action;
        gestureEdited = true;
        refreshGestureRows();
        log("设置 " + GESTURE_SHORT[abs] + " → " + ACTION_NAMES[action]);
        sendFrame(new byte[]{(byte) 0x01, (byte) GESTURE_KEY[abs], (byte) action},
                "触摸手势 " + GESTURE_SHORT[abs] + " " + ACTION_NAMES[action]);
    }

    private LinearLayout switchRow(String label, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(2), dp(8), dp(2), dp(8));
        TextView name = text(label, 15, INK, false);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ToggleView toggle = new ToggleView(this);
        toggle.setOnClickListener(listener);
        row.addView(toggle);
        return row;
    }

    private View hairLine(int topDp, int bottomDp) {
        View line = new View(this);
        line.setBackgroundColor(0xFFF1F3F7);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(topDp), 0, dp(bottomDp));
        line.setLayoutParams(lp);
        return line;
    }

    private interface Pick {
        void onIndex(int index);
    }

    /** 一行 N 格磨砂毛玻璃轨道：与噪声控制/音效同一套视觉规则 */
    private LinearLayout buildTrack(String[] labels, TextView[] views, int selected, int textSp, Pick pick) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setGravity(Gravity.CENTER_VERTICAL);
        track.setPadding(dp(5), dp(5), dp(5), dp(5));
        track.setBackground(frostTrack());
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = text(labels[i], textSp, 0xFF5A5F67, false);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setOnClickListener(v -> pick.onIndex(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.setMargins(dp(2), 0, dp(2), 0);
            if (views != null) views[i] = chip;
            track.addView(chip, lp);
        }
        if (views != null) paintTrack(views, selected);
        return track;
    }

    private void paintTrack(TextView[] views, int selected) {
        if (views == null) return;
        for (int i = 0; i < views.length; i++) {
            if (views[i] == null) continue;
            boolean active = i == selected;
            views[i].setTextColor(active ? INK : 0xFF5A5F67);
            views[i].setBackground(active ? frostChip() : null);
        }
    }

    private void addTrack(LinearLayout card, String label, LinearLayout track) {
        LinearLayout.LayoutParams labelLp = matchWrap();
        labelLp.setMargins(dp(2), dp(14), 0, dp(8));
        card.addView(sectionLabel(label), labelLp);
        card.addView(track, matchWrap());
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(18));
        applyCardStyle(card);
        card.setElevation(dp(7));
        allCards.add(card);
        return card;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(cardGapDp()), 0, 0);
        return lp;
    }

    private int cardRadiusDp() {
        return cardRadiusIdx == 0 ? 16 : (cardRadiusIdx == 2 ? 28 : 22);
    }

    private int cardGapDp() {
        return cardGapIdx == 0 ? 8 : (cardGapIdx == 2 ? 16 : 12);
    }

    /** 卡片底：白瓷实底 / 磨砂渐变 / 雾灰 / 微光蓝，圆角跟外观设置同一个值 */
    private void applyCardStyle(View view) {
        if (view == null) return;
        int r = cardRadiusDp();
        GradientDrawable bg;
        switch (cardMat) {
            case 0:
                bg = glass(0xFFFFFFFF, 0xFFFCFDFE, 0x141D2029, r);
                break;
            case 2:
                bg = glass(0xFFF5F6F8, 0xFFEDEFF2, 0x12000000, r);
                break;
            case 3:
                bg = glass(0xFFF3F7FD, 0xFFE7EFF9, 0x161F4E8C, r);
                break;
            default:
                bg = glass(GLASS_TOP, GLASS_BOTTOM, GLASS_STROKE, r);
                break;
        }
        view.setBackground(bg);
    }

    /** 外观改动后即时刷新已建好的卡片，不必重启 */
    private void applyAppearance() {
        for (LinearLayout c : allCards) {
            if (c == null) continue;
            applyCardStyle(c);
            ViewGroup.LayoutParams lp = c.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                ((LinearLayout.LayoutParams) lp).setMargins(0, dp(cardGapDp()), 0, 0);
                c.setLayoutParams(lp);
            }
        }
        if (homeGrid != null) buildHomeGrid();
    }

    private TextView sectionLabel(String value) {
        TextView view = text(value, 12, 0xFF8B9099, false);
        view.setPadding(0, 0, 0, dp(12));
        return view;
    }

    private TextView action(String value, boolean primary, View.OnClickListener listener) {
        TextView view = text(value, 14, primary ? Color.WHITE : INK, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(44));
        view.setPadding(dp(12), dp(10), dp(12), dp(10));
        view.setBackground(primary
                ? glass(0xFF32363E, 0xFF15171B, 0x33FFFFFF, 16)
                : glass(0xFFFFFFFF, 0xFFEDEFF3, 0xA6FFFFFF, 16));
        view.setElevation(dp(primary ? 5 : 1));
        view.setOnClickListener(listener);
        return view;
    }

    private TextView text(String value, float sp, int color, String typefaceName) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(typefaceName, Typeface.NORMAL));
        return view;
    }

    /** 磨砂毛玻璃轨道：半透明浅灰 + 顶部白色高光，像控制中心那种雾面玻璃 */
    private GradientDrawable frostTrack() {
        GradientDrawable d = new GradientDrawable();
        d.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        d.setColors(new int[]{0xF2E7EAEE, 0xF2DCE0E6});
        d.setCornerRadius(dp(26));
        d.setStroke(Math.max(1, dp(1)), 0xCCFFFFFF);
        return d;
    }

    /** 磨砂白药丸：选中块，白雾面 + 细描边 */
    private GradientDrawable frostChip() {
        GradientDrawable d = new GradientDrawable();
        d.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        d.setColors(new int[]{0xFFFFFFFF, 0xFFF7F8FA});
        d.setCornerRadius(dp(20));
        d.setStroke(Math.max(1, dp(1)), 0xFFFFFFFF);
        return d;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return view;
    }

    /** 液态玻璃底：半透明白 + 微渐变 + 高光描边 */
    private GradientDrawable glass(int topColor, int bottomColor, int strokeColor, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setOrientation(GradientDrawable.Orientation.TL_BR);
        drawable.setColors(new int[]{topColor, bottomColor});
        drawable.setCornerRadius(dp(radiusDp));
        drawable.setStroke(Math.max(1, dp(1)), strokeColor);
        return drawable;
    }

    private GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void log(String message) {
        ui.post(() -> {
            if (logView == null) return;
            logBuf.append(message).append('\n');
            if (logBuf.length() > 50000) logBuf.delete(0, logBuf.length() - 45000);
            logView.setText(logBuf.toString());
        });
    }

}
