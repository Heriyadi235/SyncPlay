package com.xigaigai.syncglance.receiver;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.smartdevicelink.transport.SdlBroadcastReceiver;
import com.smartdevicelink.transport.TransportConstants;
import com.smartdevicelink.util.AndroidTools;
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.util.Log2;

/**
 * SDL 官方生命周期入口。
 *
 * <h3>为什么不能只用自己的 BootReceiver</h3>
 * SDL 的连接是<b>车机主动发起</b>的，本应用能做的只有「把 RouterService 挂起来等着」。
 * 官方把这件事封装进 {@link SdlBroadcastReceiver}，它会监听三个关键事件：
 *
 * <ol>
 *   <li>{@code ACL_CONNECTED} —— 蓝牙连上，唤起 RouterService 开始监听 RFCOMM</li>
 *   <li>{@code sdl.router.startservice} —— RouterService 反过来唤醒应用进程</li>
 *   <li>{@code USB_ACCESSORY_ATTACHED} —— USB 传输（本车用不到）</li>
 * </ol>
 *
 * 自己写 receiver 只监听了第 1 个，漏掉了第 2 个 —— 而那正是
 * 「应用进程不在、RouterService 收到车机连接后需要把应用叫起来」的通道。
 *
 * <h3>onSdlEnabled 什么时候被调用</h3>
 * 只有当 RouterService <b>已经跟车机建立了连接</b>，并且信任列表校验通过时才会回调。
 * 所以它里面可以放心地直接去建 SDL proxy —— 此时传输层已经通了。
 *
 * <h3>应用后启动怎么办</h3>
 * 官方给了 {@link SdlBroadcastReceiver#queryForConnectedService(Context)}：
 * 主动去问「现在有没有已连接的 RouterService」。App 冷启动时调一次，
 * 如果上车时应用没起来、后来才打开，就能补上这一问。
 * 注意官方文档强调：<b>车机端还得重新做一次 SDP 查询</b>才知道多了这条记录，
 * 这一步不受应用控制。
 */
public class SdlReceiver extends SdlBroadcastReceiver {

    private static final String TAG = "SdlReceiver";

    /**
     * 告诉 SDL 库：本应用的 RouterService 是哪个类。
     *
     * 必须返回我们自己声明的子类，不能返回库里的基类 ——
     * 库会在运行时检查并在 debug 模式下直接抛异常。
     *
     * <p>⚠ 返回类型这里**故意写全限定名**、并且文件顶部**不 import** 库的
     * {@code SdlRouterService}：我们自己的子类跟它同名（官方 <b>Must</b>：
     * 本地类必须叫 {@code SdlRouterService}），而 Java 的**单类型 import 会遮蔽
     * 同包同名类** —— 一旦 import 了库那个，`SdlRouterService.class` 就会解析成
     * 基类，运行时直接被库判非法。官方文档也专门警告过这一点。</p>
     */
    @Override
    public Class<? extends com.smartdevicelink.transport.SdlRouterService> defineLocalSdlRouterClass() {
        return SdlRouterService.class;
    }

    /**
     * 车机已经连上 RouterService，把 SDL 服务拉起来建 proxy。
     *
     * <h3>单路：Android 12+ 只发 PendingIntent</h3>
     *
     * 官方（[SDL-0345] Accepted / Integration Basics）的写法：
     *
     * <pre>
     *   intent.setClass(context, SdlService.class);        ← ★ 关键的一句
     *   PendingIntent pi = intent.getParcelableExtra(PENDING_INTENT_EXTRA);
     *   pi.send(context, 0, intent);                       ← fillIn 把 component 填进去
     * </pre>
     *
     * <h3>★ 上次为什么失败：漏了 setClass</h3>
     * 库建那个 PendingIntent 时用的是
     * {@code FLAG_MUTABLE | Intent.FILL_IN_COMPONENT}（= 0x02000008），目标 Intent 是
     * <b>空的 `new Intent()`</b> —— 它故意什么都不带，等着应用把「自己的服务组件」填进去。
     *
     * <p>2026-11-21 ~ 11-24 那几版<b>没有调 {@code setClass()}</b>，于是 fillIn 没有
     * component 可填 → 实际执行的是「只有包名」的启动 → system_server 报 not found →
     * 服务没起来，而 {@code send()} 照样不报错（静默失败）。当时误判成"库的限制"，
     * 把整条路删了。2026-11-29 补上这一行后一次成功，
     * 详见 {@code docs/sdl生命周期-场景对照.md} 注②。</p>
     *
     * <h3>为什么不再同时 startSelf 兜底</h3>
     * 两条都发会让 {@code onStartCommand} 被调用两次，日志里分不清是谁真正起了作用
     * —— 2026-11-24 那次误判就是这么来的（双路都打日志、只有一条进了服务）。
     * 现在 API 31+ <b>只发 PendingIntent，发不出去也不自己 start</b>：
     * 服务没起来 = 官方路径断了，一眼可查。
     *
     * <p>API &lt; 31 上库不会往广播里塞这个 extra（{@code SdlRouterService} 字节码：
     * {@code if (SDK_INT >= 31) putExtra("pending_intent", pi)}），那时才走
     * {@code startForegroundService} —— 那是官方 Integration Basics 的 else 分支，
     * 不是兜底。</p>
     */
    @Override
    public void onSdlEnabled(Context context, Intent intent) {
        Log2.i(TAG, "★ onSdlEnabled —— 车机已连通 RouterService，启动 SdlService");

        /*
         * ★ 先确保 Router 在前台窗口（2026-11-22 加，配合受控重试）。
         *
         *   实车发现：onSdlEnabled 触发 ≠ Router 已经 ready ——
         *   它只是收到 sdl.router.startservice 广播，而广播到达时 Router 的
         *   SDP/RFCOMM 可能还没就绪。5.x 的 TransportManager 绑不上就同步 onDestroy，
         *   于是出现「onSdlEnabled → 服务创建 → 5ms 秒退」。
         *
         *   这里先 wakeRouter() 让 Router 重新进前台、重新挂监听，
         *   给 SdlManager 一个更高概率能绑上的状态。这是辅助手段，
         *   真正的兜底在 SdlService 的受控重试（秒失败时延迟重建）。
         */
        wakeRouter(context);

        /*
         * ★ 官方 Must（Android 14 / API 34 及以上）：先检查有没有
         *   connectedDevice 类型的前台服务权限，没有就**直接放弃启动**。
         *
         *   官方示例：
         *     if (!AndroidTools.hasForegroundServiceTypePermission(context)) { ... return; }
         *
         *   API 34 起，启动带 connectedDevice 类型的 FGS 必须有「已连接的设备」
         *   或对应权限，否则 startForegroundService 抛
         *   ForegroundServiceStartNotAllowedException。不预先检查的话异常会被
         *   catch 吞掉，服务起不来，车机侧表现为「正在连接」直到超时。
         *
         *   本机是 Android 15（API 35），早在这条规则的适用范围内。
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                if (!AndroidTools.hasForegroundServiceTypePermission(context)) {
                    Log2.w(TAG, "缺少 connectedDevice 前台服务权限，按官方要求放弃启动 SdlService");
                    return;
                }
            } catch (Throwable t) {
                // 检查本身出问题不能挡住启动，记一笔继续
                Log2.w(TAG, "检查前台服务类型权限时异常: "
                        + t.getClass().getSimpleName() + " " + t.getMessage());
            }
        }

        /*
         * ★ 单路启动 —— 官方 Android 12+ 路径
         *
         *   只发 Router 递来的 PendingIntent，**不再**紧跟着 startSelf。
         *   谁真正起了作用，看 SdlService 打的「服务启动来源」那一行
         *   （单路之下它应当有且只有一条）。
         *
         *   细节见方法上方 javadoc 与 {@link #startViaPendingIntent}。
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && intent != null) {
            // ★ 必须：告诉 PendingIntent 的 fillIn 要启动哪个组件。
            //   缺这一句 = fillIn 无 component 可填 = 只有包名的启动 = 服务起不来。
            intent.setClass(context, SdlService.class);
            if (!startViaPendingIntent(context, intent)) {
                Log2.e(TAG, "★ 官方 PendingIntent 路径没发出去，SdlService 未能启动"
                        + "（单路，不会有第二次启动；见 docs/sdl生命周期-场景对照.md 注②）");
            }
            return;
        }

        /*
         * API < 31：库的广播里根本没有 PendingIntent（SdlRouterService 里 31 以下不生成），
         * 走官方 else 分支 —— 自己 start。
         */
        startSelf(context, intent);
    }

    /**
     * 官方 Android 12+ 路径：发 Router 递来的 PendingIntent 来启动服务。
     *
     * <p>前提是调用方已经 {@code intent.setClass(context, SdlService.class)} ——
     * 库那个 PendingIntent 是 {@code FLAG_MUTABLE | FILL_IN_COMPONENT}，
     * 只负责"以 Router（前台服务）的身份"执行，组件由我们填。</p>
     *
     * @return true = 已发出（**不代表一定成功**，见 {@link #onSdlEnabled} 的说明）
     */
    private boolean startViaPendingIntent(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;   // API 31+
        if (intent == null) return false;

        Object extra;
        try {
            extra = intent.getParcelableExtra(TransportConstants.PENDING_INTENT_EXTRA);
        } catch (Exception e) {
            Log2.e(TAG, "读广播里的 PendingIntent 时异常: "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
        if (!(extra instanceof PendingIntent)) {
            // 31+ 上按库的实现不该发生；真发生了说明库改了行为或广播被裁剪 —— 这条日志就是线索
            Log2.e(TAG, "广播里没有可用的 PendingIntent（extra="
                    + (extra == null ? "null" : extra.getClass().getSimpleName())
                    + "），官方路径无法执行");
            return false;
        }

        try {
            ((PendingIntent) extra).send(context, 0, intent);
            Log2.i(TAG, "已通过 PendingIntent 启动 SdlService（官方 Android 12+ 路径）");
            return true;
        } catch (PendingIntent.CanceledException e) {
            Log2.e(TAG, "PendingIntent 已失效（CanceledException）", e);
            return false;
        } catch (Exception e) {
            Log2.e(TAG, "PendingIntent.send 失败（" + e.getClass().getSimpleName()
                    + "）", e);
            return false;
        }
    }

    /*
     * 2026-11-29 定案：这条路是**通的**，2026-11-24 的"结构性走不通"结论是错的。
     *
     *   那次删掉它之后，实车上依然是「首次连接失败、重试 1 次成功」，
     *   说明删掉 PendingIntent 并没有解决问题（问题在受控重试的时序）。
     *   补回 `intent.setClass(context, SdlService.class)` 之后，
     *   日志第一次出现「服务启动来源: PendingIntent（官方 Android 12+ 路径）」，
     *   且没有秒失败 —— 因为这条路径下服务是由 Router（前台服务身份）拉起的，
     *   不受后台启动限制。
     *
     *   依据：SDL-0345（Accepted）与官方 Integration Basics 的示例代码。
     */

    /**
     * 拉起 SdlService —— <b>只用于 API &lt; 31</b>。
     *
     * <p>API 31+ 走 {@link #startViaPendingIntent}（库那个 PendingIntent 只为 31+
     * 创建）。这里存在只是因为本应用 {@code minSdk = 24}：24~30 上库根本不给
     * PendingIntent，只能自己 start。</p>
     *
     * <h3>为什么用 {@code startForegroundService}</h3>
     * `SdlService` 是**前台服务**（通知见 {@code docs/通知移除与存活权衡.md}）。
     * `startForegroundService` 的契约是「5 秒内必须 `startForeground()`」，
     * 本服务在 {@code onStartCommand}` 第一行就进前台，满足契约。
     *
     * <h3>为什么后台启动不会被拦</h3>
     * Android 8+ 限制「后台应用启动服务」、12+ 限制「后台启动前台服务」，
     * 而这条路径满足三点：
     * <ul>
     *   <li>本广播来自<b>同 uid 的 Router 进程</b>，它正跑着前台服务
     *       （{@code com.smartdevicelink.router}）—— 整个 uid 处于
     *       foreground-service 状态，不受后台启动限制；</li>
     *   <li>即便进程是从零被拉起，receiver 执行期间 App 在临时白名单里；</li>
     *   <li>API 34+ 的 `connectedDevice` 类型前置条件在 {@link #onSdlEnabled} 里先查过。</li>
     * </ul>
     *
     * <p>万一仍被拦，会抛 {@code IllegalStateException} /
     * {@code ForegroundServiceStartNotAllowedException}。这里**不静默吞掉**：
     * 打 ERROR 级日志 + 完整堆栈，便于一眼看出该不该回退。</p>
     */
    private void startSelf(Context context, Intent intent) {
        try {
            Intent i = new Intent(context, SdlService.class);
            if (intent != null) {
                // 把 SDL 给的附加信息透传下去（目前用不到，但保持官方推荐写法）
                i.putExtras(intent);
                i.setAction(intent.getAction());
            }
            /*
             * 诊断标记：让 SdlService 区分「这条启动是自己 start 的」。
             * 不带它 = 走的是 Router 递来的 PendingIntent（官方路径）——
             * 这是判断"官方路子到底通没通"的唯一可靠信号（send() 失败是静默的）。
             * 必须放在 putExtras(intent) 之后，免得被广播的 extras 覆盖。
             */
            i.putExtra(SdlService.EXTRA_START_FROM_SELF, true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
            Log2.i(TAG, "已直接启动 SdlService（startForegroundService）");
        } catch (Exception e) {
            Log2.e(TAG, "★ 启动 SdlService 失败（若为 ForegroundServiceStartNotAllowed，"
                    + "说明系统拦了后台启动前台服务，见 docs/通知移除与存活权衡.md）", e);
        }
    }

    /**
     * 手动唤醒 RouterService，重新打开「等待车机连接」的前台窗口。
     *
     * <h3>为什么需要这个</h3>
     * 本车机（SYNC 1.1）**不会自动发现 App**，必须用户在车机上点「查找移动应用」。
     * 而 RouterService 的前台窗口只有 10~20 秒（那条带倒计时的 SDL 通知），
     * 错过就退到后台，之后车机再查找也找不到。
     *
     * <p>于是加了这个「手动开窗」：用户点一下，Router 重新进前台、
     * 倒计时重新开始，这时候在车机上点「查找移动应用」就能连上。</p>
     *
     * <h3>实现依据（SdlRouterService 源码）</h3>
     * {@code onStartCommand} 里：
     * <pre>
     *   if (intent.getBooleanExtra(FOREGROUND_EXTRA, false)) {
     *       if (!isPrimaryTransportConnected()) {
     *           enterForeground("Waiting for connection...", timeout, false);
     *           resetForegroundTimeOut(timeout);
     *       } else {
     *           enterForeground(createConnectedNotificationText(), 0, true);
     *       }
     *   }
     * </pre>
     * 所以只要带 {@link TransportConstants#FOREGROUND_EXTRA} = true 启动它即可。
     *
     * <p>用 {@code startForegroundService} 是安全的：这条路径里库自己会调
     * {@code enterForeground}，不会触发「5 秒没 startForeground」的 ANR。</p>
     *
     * @return true = 请求已发出
     */
    public static boolean wakeRouter(Context context) {
        if (context == null) return false;
        try {
            Intent i = new Intent(context, SdlRouterService.class);
            i.setAction(TransportConstants.ROUTER_SERVICE_ACTION);
            i.putExtra(TransportConstants.FOREGROUND_EXTRA, true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
            Log2.i(TAG, "已请求唤醒 RouterService（重新打开等待窗口）");
            return true;
        } catch (Exception e) {
            Log2.w(TAG, "唤醒 RouterService 失败: "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
    }

    /**
     * 应用冷启动时补一次「现在连上了吗」。
     *
     * 场景：上车时应用没起来 → 车机连不上放弃 → 用户后来才打开应用。
     * 这时 RouterService 可能已经退到后台，主动问一句能让它重新挂起来。
     *
     * ★ 官方推荐写法，但要注意 debug 包下库会先跑 IntegrationValidator，
     *   配置不符会抛 RuntimeException，所以这里必须吞掉异常，
     *   否则用户一开应用就崩。
     *
     * @return true = 调用成功；false = 抛异常了（调用方可以稍后重试）
     */
    public static boolean pokeIfBluetoothConnected(Context context) {
        if (context == null) return false;
        try {
            queryForConnectedService(context);
            Log2.i(TAG, "已调用 queryForConnectedService（探测已连接的车机）");
            return true;
        } catch (Exception e) {
            // 打上类型名：这条常常 message 为空，只打 getMessage() 查不出东西
            Log2.w(TAG, "queryForConnectedService 失败: "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
    }
}
