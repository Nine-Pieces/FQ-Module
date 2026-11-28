# 番茄净化 · FanqieLite

一个只作用于番茄小说（`com.dragon.read`）的 LSPosed 模块：去广告、去运营弹窗、去开屏，
把底栏 / 频道栏 / 书架 / 阅读页上那些推广告和拉活跃的入口收掉，只留看书要用的东西。

实测环境：番茄小说 **7.4.7.32**，ColorOS 16（Android 15），LSPosed。

> 没有 Activity、没有桌面图标、没有设置页、没有开关。装完在 LSPosed 里勾上作用域即可，
> 所有功能写死常开。要卸载只能去系统设置 → 应用 → 番茄净化。

## 它做什么

| 模块 | 规则 |
|---|---|
| 去广告 | 阅读页广告行按方法形状挂载（返回 `View` 的渲染工厂一律返回 null）；`ads` 类名前缀的 View 插入即收 |
| 去弹窗 | `PopProxy#enqueue/#popup` 读 `IProperties.getID()`，比对 78 条已知 ID + 关键词兜底 |
| 去开屏 | `SplashActivity` 启动后 120/400/800/1500ms 连点「跳过」，另按类名兜底 |
| 去浮层 | 金币胶囊、红包气泡、推广卡片（词表判定 + 在列表里的不动） |
| 底栏 | 只留「书城」「书架」，收掉短剧 / 赚钱 / 我的 |
| 频道栏 | 只留「推荐」「小说」；**页面本身从 adapter 的数据源里删掉**，pager 只剩两页，横滑正常但滑不过第二页 |
| 书架 | 顶部整条横带（今日听读 / 打卡 / 筛选 / 编辑）、「你追更的书籍已更新 N 章」横幅、末尾「导入本地书 / 畅享免费听书」推广卡、推荐 / 最近看过整块 |
| 阅读页 | 顶部 / 底部的「发讨论 / 圈子」；同一组里的「加入书架」保留（只收那两项，不收容器） |
| 设置入口 | 书架顶部「圈子」右侧注入「设置」，短按进番茄原生设置页 |

"看不见但点得动"也算没删干净，所以被收起的格子连**点击**一起断掉（见下）。

## 安装

1. 手机已 root，装好 LSPosed（Zygisk / Riru 版都行），模块 API 版本 ≥ 82。
2. 安装 `FanqieLite-x.y.z.apk`。
3. LSPosed 管理器 → 模块 → 勾选「番茄净化」→ 作用域勾上「番茄小说」。
4. 强制停止番茄小说再打开（改完模块版本也必须强停一次，否则仍是旧代码在跑）。

## 实现要点（踩过的坑）

### 触发点

只有两个可靠：`ViewGroup#addView` 和 `Instrumentation#callActivityOnResume`。

- 番茄的文本控件重写了 `setText`，钩 `android.widget.TextView#setText` 一个都不触发；
- 切 tab 不走 resume，也不重新 addView 整页 → 再靠 1.8s 的低频轮询兜底
  （只在宿主前台且有窗口焦点时跑，只走 `Clean`）。

### 不闪

只靠 `OnPreDrawListener` 不够——那时宿主已经量过一次、布局跑完了，横带会闪一帧，
阅读页右下角的「听」圆钮还会按旧底栏高度先落位、再跳到新位置。

所以改成在 `addView` 那一刻就判定：能按**类名**认出来的
（书架 `AppBarLayout`、阅读页 `social.pagehelper.reader.helper.*`）直接 `GONE`，
此时控件还没测量，第一帧就不存在；认不出的才退回 `OnPreDraw` + 轮询。

### 收起方式

分三档，能用哪一档就用哪一档：

1. **删数据**（最彻底）：书城频道那 11 页是 `SlidingTabLayout$j` 这个
   `FragmentPagerAdapter` 里的三个等长 `List`（页面 / 标题 / 类型）。三个一起裁到前两项，
   `notifyDataSetChanged()`，pager 的 `getCount()` 就变成 2 —— 之后的页连 Fragment
   都不会再创建。这才叫删掉。
2. **`GONE`**：书架顶部 `AppBarLayout`、阅读页 `social.pagehelper.reader.helper.*`。
   不测量、不占位、不接收触摸，对这一页来说等于不存在。
3. **`INVISIBLE` + 高度归零**：列表里的格子（导入本地书 / 推荐块）。
   `GONE` 会让宿主留下的旧边界一直"活着"，`INVISIBLE` 配高度归零才在列表里不留白。

**为什么不全部 `removeView`**：试过，两条都崩。摘 `AppBarLayout` →
`BookshelfTabFragmentV2.onCreateContent` 里 `lateinit` 字段没初始化
（它靠 `findViewById` 拿节点）；摘频道标签 → `SlidingTabLayout.onPageScrolled`
对 null 取宽直接 NPE。宿主把这些节点当成自己结构的一部分，抽掉就出事。
所以只有数据源那层可以真删，视图层能做的上限是"不占位 + 不可点"。

收起的节点记进 `SLOTS`，宿主把这块回收去显示别的内容时（`probe` 文案不在了）3 秒后自动还原，
避免出现「隐形书格」。固定不动的区块标成 `permanent`，永不还原。

`View#setVisibility` 上还有一道守卫：被判定「整块删掉」的节点记进 `GONED`
（`WeakHashMap`，查表 O(1)），宿主想把它设回 `VISIBLE` 就当场按回 `GONE`。

### 「看不见但点得动」

书架末尾「导入本地书」那一格，宿主是**按坐标**判断按了哪一项的（不是靠控件的点击回调）。
只把它藏起来（`GONE` / `INVISIBLE` / `height=0` / `layout()` 压平都试过）没用——
宿主下一次布局会把高度重新算回 711，手指按上去照样弹「从电脑导入 / 从本机导入」。

最后是在列表的触摸事件上拦：动态代理实现宿主的 `OnItemTouchListener`
（模块里没有 androidx 依赖，接口从 `addOnItemTouchListener` 的参数类型上反射取），
注册在最后 → RecyclerView 从后往前问，第一个就是我们；按下时命中被收起的格子就吃掉这一次
（只在 `ACTION_DOWN` 判，`MOVE` 不判，否则滑动会被拦腰掐断）。

代价：手指正好落在那一格空白上起手滑动，这一下滚不动列表。影响仅限那一格。

### 其他

- `hookAllMethods` 对同一方法重复挂钩是**覆盖**不是叠加，所以 `addView` / `setText` 各只挂一次，
  内部按职责分发给 `BottomBar` / `Clean`。
- 注入「设置」用 `WRAP×WRAP + gravity=BOTTOM + 继承左邻 leftMargin`，
  插入后等一帧按 `anchor.getLeft() - prev.getRight()` 校正，间隙与原生 tab 一致（56px）。
- 判据一律写成「看容器里有哪几个文字」+「类名特征」，宿主改 id、改方法名都不受影响。

### 拿不到的

书城搜索框的热搜占位词、书城右下角的发帖圆钮、阅读页右下角那个「听」圆钮，
都是 Compose / 自绘浮层，视图树这一层认不准，按需求不碰。

## 日志

LSPosed 日志里过滤 `FqLite`（关键节点常开；`Log.d` 明细默认关闭，改 `DEBUG = true` 重编）：

```
===== 番茄净化 v1.6.8 注入 com.dragon.read =====
  [OK] 阅读页广告行 4 处（类命中 4/4）
  [OK] PopProxy 弹窗入口 x6（ID 表 78 条）
  [总] hook 结果：命中 16 项，缺失 0 项
[底栏] 已隐藏 短剧 赚钱 我的（文案落地，剩余 2 项）
[频道] 已从页列表删除 经典 知识 听书 看剧 视频 短篇 漫画 新书 商城，只剩 推荐 / 小说 两页
[频道] 标签栏收起 商城 新书 漫画 短篇 视频 看剧 听书 知识 经典（页面已从列表删除）
[净化] 先手收起 AppBarLayout
[净化] 收起 书架顶部 AppBar
[净化] 先手收起 BookshelfCoinBarView
[净化] 先手收起 ReaderFansClubEntryHelper$b
[设置] 已在「圈子」右侧注入设置（第 4 位）
```

## 构建

没有 Gradle，`build.sh` 一路 `aapt2 → javac → d8 → zip → zipalign → apksigner`：

```bash
cd fqmini && bash build.sh     # 产物 out/FanqieLite-<version>.apk
```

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
