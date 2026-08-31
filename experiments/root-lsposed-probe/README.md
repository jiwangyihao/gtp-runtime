# Root + LSPosed H0/H1 只读探针

该独立实验工程仅验证：

- 现代 libxposed 模块是否只在 `jp.gree_ent.mushoku` 作用域加载；
- 目标进程中的 `libunity.so` 与 `libil2cpp.so` 是否可被只读观察。

它不修改函数参数、返回值、游戏内存、包身份、安装来源、许可证或 Integrity。`scope.list` 只有目标包，`staticScope=true`。ShadowHook 只注册 linker `.init`/`.init_array` 前后回调；native 回调把固定字段写入预分配槽，Java watcher 异步转发，不在 linker 回调内调用 JNI 或扫描 `/proc`。

结构化日志 tag 为 `GtpHookProbe`：

- `MODULE_LOADED`、`PACKAGE_LOADED`；
- `NATIVE_LINKER_OBSERVER_READY` / `NATIVE_LINKER_OBSERVER_ERROR`；
- `LINKER_LOAD_PHASE`：linker pre/post 的真实加载线程、单调时间、load address 和 path；
- `LINKER_EXISTING_SNAPSHOT`：注册后用 `dl_iterate_phdr` 发现的既有 ELF，不冒充 pre/post；
- `LIBRARY_READY`：Java watcher 读取 `/proc/self/maps` 的异步交叉校验；
- `WATCHER_FINISHED`；
- `LIFECYCLE_METHODS_RESOLVED` / `LIFECYCLE_HOOK_INSTALLED`：运行时 classloader 解析和 Hook 安装结果；
- `INITIAL_RESUME`：首次进入，不计作恢复；
- `PAUSE`、`PAUSE_DUPLICATE`、`PAUSE_BEFORE_INITIAL_RESUME`；
- `RESUME`：仅在同一进程先观测到有效 `PAUSE` 后产生；
- `RESUME_IGNORED_NO_PAUSE` / `RESUME_RECONFIRM_DUPLICATE_SUPPRESSED`；
- `READY_RECONFIRMED`：独立线程重新读取并比较两库映射；
- `READY_RECONFIRM_DEFERRED` / `READY_RECONFIRM_FAILED`：基线未就绪、映射变化或执行失败；
- `SCOPE_VIOLATION`（任何出现都视为 H0 失败）。

固定依赖：ShadowHook `1.1.1`，AAR SHA-256 `cc1545a950ee42d28862ea1ac49a478a60204a562b7559ae44585423ec8721a3`，MIT License。

该工程是 Root 试验台载荷，不是免 Root 产品模块。H0 已通过；H1 已在 `installerPackageName=com.android.vending` 的安装归因 B 条件下取得同 PID `INITIAL_RESUME → PAUSE → RESUME → READY_RECONFIRMED` 并通过。该条件由 `install-multiple -i com.android.vending` 建立，不能证明 Play ownership、许可证、PAIRIP 或 Integrity 通过；早期 `LicenseActivity`/Play Store paywall 阻塞运行仍作为历史记录保留。H2 的模块禁用态对照尚未执行。持久化脱敏证据见 `docs/experiments/root-lsposed-h0-h1-evidence.json`、`docs/experiments/h0-scope-cold-start-evidence.json`、`docs/experiments/h1-b-installer-attribution-evidence.json`、`docs/experiments/h1-b-lsposed-scope-evidence.json` 和 `docs/experiments/h1-b-resume-evidence.json`；受控原始捕获的文件名、SHA-256 与字节数由这些证据记录。
