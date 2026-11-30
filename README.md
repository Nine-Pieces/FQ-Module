# 番茄净化 · FanqieLite

一个只作用于番茄小说（`com.dragon.read`）的 LSPosed 模块：去广告、去弹窗、去悬浮圆钮，
把底栏 / 频道栏 / 书架 / 阅读页上那些推广告和拉活跃的入口收掉，只留看书要用的东西。

当前版本 **v1.6.48**（versionCode 75）。实测环境：番茄小说 **7.4.7.32**，ColorOS 16（Android 15），LSPosed。
19 个钩子全部命中，零崩溃。

> 没有 Activity、没有桌面图标、没有设置页、没有开关。装完在 LSPosed 里勾上作用域即可，
> 所有功能写死常开。要卸载只能去系统设置 → 应用 → 番茄净化。

## 它做什么

| 模块 | 规则 |
|---|---|
| 去广告 | 阅读页 4 类广告行（自然流 / 章前品牌 / 一站式 / 迷你）按方法形状挂在渲染工厂上，一律返回 null；广告位总闸 `checkAdAvailable`、开屏总闸 `canShowScreenAd` 返回 false；广告类 View 按类名特征 + `com.dragon.read.ad.` 包名前缀收掉（关键词必须落在单词开头，不误伤 `LoadView` 这类正常名字） |
| 去弹窗 | `PopProxy#enqueue/#popup` 读 `IProperties.getID()`，比对 78 条已知 ID，不匹配才放行；广告 / 营销类 Dialog、PopupWindow 按词表直接关 |
| 去开屏 | `SplashActivity` 启动后 120/400/800/1500ms 连点「跳过」，另按类名兜底 |
| 去浮层 | 金币胶囊、红包气泡、推广卡片，26 条营销词表判定（领取 / 提现 / 开宝箱 / 领金币等）；列表里的书不会被误伤 |
| 悬浮圆钮 | 阅读页右下「听书」：让宿主的创建判断 `rx6.r#z` 返回 false；书城右下「发帖」：让 `disableBookMallEditor` 返回 true。两者都加视图层兜底拦截 |
| 底栏 | 只留「书城」「书架」：短剧 / 赚钱 / 视频由 `hasVideoTab` 等三个宿主开关源头关掉，其余视图层收起 |
| 频道栏 | 只留「推荐」「小说」：从 adapter 的三个等长 List 里真删页面数据，再调宿主自己的 `n()` 重建标签；横滑恢复正常，只能在两页之间切 |
| 书架 | 顶部整条横带（今日听读 / 打卡 / 筛选 / 编辑）、追更横幅；顶部 tab 只留「书架」「历史」，**收藏 / 圈子两个页面从 adapter 数据里真删**（划不过去）；末尾「导入本地书」格从源头不追加（钩 `d74.b#a` 直接返回原列表），adapter 层删除 + 触摸拦截作兜底 |
| 书架右上角 | 删掉搜索（放大镜）和「更多」（三个点），原位放「设置」；「设置」的笔画右边缘和下面书卡右边缘对齐（实测距屏右 77px）；竖向和「书架 / 历史」**底对齐**（按基线对齐，实测墨迹底 223 vs 222）。「书架」「历史」两个标签保持宿主原生位置，一行代码没动 |
| 历史页 | 顶部整条工具条收起：「筛选 / 编辑」按最近公共容器收，`全部 / 阅读 / 听书` 那排过滤条按类名（`ScrollHistoryTabLayout`）整块收；只收横栏本身，列表不受牵连 |
| 阅读页 | 顶部 / 底部的「发讨论 / 圈子」收起；同一组里的「加入书架」保留（只收那两项，不收容器） |
| 书城顶部 | 「搜索框 + 分类」整行**真删**；「推荐 / 小说」按书架页量到的基准摆：浮层去掉多出来的 14px 顶部内边距、标签行高收回到 26dp、`SlidingTabLayout` 左边距 8dp，落点和「书架 / 历史」同一条线（实测 161~218 vs 164~222）；右上角补一个放大镜（书架原生 `drawable/axr`，边长 = 选中标签字号 ×1.3，墨迹 58px 与汉字等高，底对齐），点了进番茄自己的搜索页（`dragon1967://search`）；内容区上提靠平移最外层 `ku_`（列表和它的父层一像素不动，否则榜单切换条会自己消失），上提量记在 `LIFT` 里，宿主把层高改回去时逐层补齐（`iox` 到 `ku_` 之间逐层 +delta），顶部和底部都不留空白 |
| 详情页 | 书封面右上角小字「听书」收起，「加入书架」保留 |
| 设置入口 | 书架右上角原搜索 / 更多按钮的位置放「设置」，短按进番茄原生设置页 |

"看不见但点得动"也算没删干净，所以被收起的格子连**点击**一起断掉（见下）。

## 没做的 / 做不到的

- **搜索框推荐词**：书城搜索栏的推荐词是 Compose 绘制，视图树里没有对应 View，追了多层没有注入口，放弃（整行已经在 1.6.23 删掉）。
- **书架底部「猜你喜欢」推荐块**：没动。番茄自带叉号可关，关了会记住，用宿主自己的功能即可。
- **底栏多余 tab、阅读页「发讨论 / 圈子」、书架听读横带**：只做到视图层 `GONE`，没做到真删。宿主会按 id / 下标回读这些节点，直接摘掉会崩（`lateinit` 未初始化、空指针）。
- **没有去更新**：这一项没做。
- **模块没有设置界面**，不能单独开关某一项功能。

## 安装

1. 手机已 root，装好 LSPosed（Zygisk / Riru 版都行），模块 API 版本 ≥ 82。
2. 安装 `FanqieLite-x.y.z.apk`。
3. LSPosed 管理器 → 模块 → 勾选「番茄净化」→ 作用域勾上「番茄小说」。
4. 强制停止番茄小说再打开（改完模块版本也必须强停一次，否则仍是旧代码在跑）。

## 实现要点（踩过的坑）

### 触发点

可靠的是 `ViewGroup#addView` 和 `Instrumentation#callActivityOnResume`。

- 番茄的文本控件重写了 `setText`，钩 `android.widget.TextView#setText` 一个都不触发；
- 切 tab 不走 resume，也不重新 addView 整页 → 再靠 1.8s 的低频轮询兜底
  （只在宿主前台且有窗口焦点时跑，只走 `Clean`）。

### 不闪

只靠 `OnPreDrawListener` 不够——那时宿主已经量过一次、布局跑完了，横带会闪一帧，
阅读页右下角的「听」圆钮还会按旧底栏高度先落位、再跳到新位置。

所以改成在 `addView` 那一刻就判定：能按**类名**认出来的
（书架 `AppBarLayout`、阅读页 `social.pagehelper.reader.helper.*`）直接 `GONE`，
此时控件还没测量，第一帧就不存在；认不出的才退回 `OnPreDraw` + 轮询。

### 删干净的三档

从最彻底到最保守，能用前一档就不用后一档：

1. **让宿主自己不创建**：hook 创建前的判断方法，直接返回「不要」。
   两个悬浮圆钮（阅读页听书、书城发帖）和「导入本地书」格都走这一档。
   这一格尤其关键——宿主每次刷新书架都会重跑加工链把它加回来，
   在 adapter 层删只是下游堵，会反复拉锯；源头不追加才彻底。
2. **删数据**：书城频道那 11 页是 `SlidingTabLayout$j` 这个
   `FragmentPagerAdapter` 里的三个等长 `List`（页面 / 标题 / 类型）。三个一起裁到前两项，
   `notifyDataSetChanged()`，pager 的 `getCount()` 就变成 2；再裁标签栏里的 List 并调
   宿主自己的 `n()`（populate）重建标签，标签栏和页面一起变成 2 个。
3. **`GONE`**：书架顶部 `AppBarLayout`、阅读页 `social.pagehelper.reader.helper.*`。
   不测量、不占位、不接收触摸，对这一页来说等于不存在。

**为什么不全部 `removeView`**：试过，两条都崩。摘 `AppBarLayout` →
`BookshelfTabFragmentV2.onCreateContent` 里 `lateinit` 字段没初始化
（它靠 `findViewById` 拿节点）；摘频道标签 → `SlidingTabLayout.onPageScrolled`
对 null 取宽直接 NPE。宿主把这些节点当成自己结构的一部分，抽掉就出事。
所以视图层能做的上限是"不占位 + 不可点"。

收起的节点记进 `SLOTS`，宿主把这块回收去显示别的内容时（`probe` 文案不在了）3 秒后自动还原，
避免出现「隐形书格」。固定不动的区块标成 `permanent`，永不还原。

`View#setVisibility` 上还有一道守卫：被判定「整块删掉」的节点记进 `GONED`
（`WeakHashMap`，查表 O(1)），宿主想把它设回 `VISIBLE` 就当场按回 `GONE`。

### 「看不见但点得动」

书架末尾「导入本地书」那一格，宿主是**按坐标**判断按了哪一项的（不是靠控件的点击回调）。
只把它藏起来（`GONE` / `INVISIBLE` / `height=0` / `layout()` 压平都试过）没用——
宿主下一次布局会把高度重新算回 711，手指按上去照样弹「从电脑导入 / 从本机导入」。

最终方案是源头不追加；兜底是动态代理实现宿主的 `OnItemTouchListener`
（模块里没有 androidx 依赖，接口从 `addOnItemTouchListener` 的参数类型上反射取），
注册在最后 → RecyclerView 从后往前问，第一个就是我们；按下时命中被收起的格子就吃掉这一次
（只在 `ACTION_DOWN` 判，`MOVE` 不判，否则滑动会被拦腰掐断）。

代价：兜底生效时，手指正好落在那一格空白上起手滑动，这一下滚不动列表。影响仅限那一格。

### 其他

- `hookAllMethods` 对同一方法重复挂钩是**覆盖**不是叠加，所以 `addView` / `setText` 各只挂一次，
  内部按职责分发给 `BottomBar` / `Clean`。
- 注入「设置」用 `WRAP×WRAP + gravity=BOTTOM + 继承左邻 leftMargin`，
  插入后等一帧按 `anchor.getLeft() - prev.getRight()` 校正，间隙与原生 tab 一致（56px）。
- 判据一律写成「看容器里有哪几个文字」+「类名特征」，宿主改 id、改方法名都不受影响。
- 广告类名判断的关键词必须落在单词开头（类名开头 / 紧跟 `.` / 前一个字母大写），
  否则 `LoadView`、`ComicBookEndContinueReadView` 这类正常控件会因为含 `adview` 被误收。

### 宿主行为

宿主退后台后会把裁剪后的 2 个频道页存盘，之后冷启动直接就是 2 页、模块不再走裁剪逻辑，
日志里没有「已从页列表删除」是正常的。

## 日志

实时日志：`adb logcat -d -s FqLite`（LSPosed 写文件的日志攒够约 4KB 才落盘，会滞后）。
关键节点常开；`Log.d` 明细默认关闭，改 `DEBUG = true` 重编。

```
===== 番茄净化 v1.6.14 注入 com.dragon.read =====
  [OK] 阅读页广告行 4 处（类命中 4/4）
  [OK] PopProxy 弹窗入口 x6（ID 表 78 条）
  [OK] 阅读页「听书」圆钮 rx6.r#z -> false
  [OK] 书城「发帖」圆钮 disableBookMallEditor -> true
  [OK] 书架「导入本地书」格 d74.b#a -> 原列表（不追加）
  [总] hook 结果：命中 19 项，缺失 0 项
[底栏] 已隐藏 短剧 赚钱 我的（文案落地，剩余 2 项）
[频道] 已从页列表删除 经典 知识 听书 看剧 视频 短篇 漫画 新书 商城，只剩 推荐 / 小说 两页
[频道] 标签栏已重建，只剩 2 个标签
[书架] 已从页列表删除 收藏 / 圈子，只剩 书架 / 历史 两页
[设置] 已删除右上角搜索/更多，并在原位放入「设置」
[净化] 先手收起 AppBarLayout
[净化] 先手收起 ReaderFansClubEntryHelper$b
[设置] 已在「圈子」右侧注入设置（第 4 位）
```

## 构建

没有 Gradle，`build.sh` 一路 `aapt2 → javac → d8 → zip → zipalign → apksigner`：

```bash
cd fqmini && bash build.sh     # 产物 out/FanqieLite-<version>.apk
```

改版本要同步三处：`build.sh` 的 `VER`、`AndroidManifest.xml` 的 `versionCode` / `versionName`、
`MainHook.java` 的 `VERSION`。

需要的工具链放在 `../build/tools/`：JDK 17、`android-35/android.jar`、build-tools r34、
Xposed API 82（`api-82.jar`）。仓库里不带这些二进制，自己按路径摆好即可。

签名：仓库不带 keystore。`build.sh` 发现没有 `fq.ks` 时会用 `keytool` 现生成一个自签名证书，
**换签名覆盖安装会失败，必须先卸载旧版**。

## 免责声明

- 仅供个人学习 Xposed / Android 视图体系使用，**不要二次打包分发或商用**。
- 改的是客户端展示，不破解会员、不绕过付费；所有内容版权归番茄小说及其权利人所有。
- 用与不用自己决定，因使用本模块产生的任何后果（包括但不限于账号异常、应用更新后失效）自负。

## License

MIT
