# Ashell

安卓 SSH / Telnet / ADB 终端与 SFTP 客户端，支持导入 MobaXterm 配置、多会话终端、端口转发与自定义快捷指令。

## 功能特点

### MobaXterm 配置导入与同步
- 选择本地 `MobaXterm.ini`，输入主密码解密，按原分组、别名、地址、端口、账号与密码导入 SSH 会话。
- 支持 `[Credentials]` 凭据引用、`[Passwords]` 条目、UTF-8 / UTF-16 / GB18030 编码与中文分组名称。
- 可通过 SFTP 读取远端 `MobaXterm.ini` 一键同步；首页不再分 Tab，所有连接统一按「本地」与「导入」分组类别展示，导入会话保留原有文件夹层级，本地连接和复制副本不受同步覆盖。

![首页：分组类别与快捷指令按钮矩阵](docs/screenshots/01-home.png)

### 自定义快捷指令
- 首页 ⚡ 打开快捷指令面板：把一台已保存 SSH 主机和一条 Shell 命令绑定为快捷指令，支持新建、编辑、删除、一键运行。
- 首页上方直接显示快捷指令按钮矩阵，点按钮即可运行；右上角「管理」或 ⚡ 可进入编辑面板。
- 运行通过独立任务底部半屏小窗展示结果：上半屏保留调用方界面，顶部为指令名，弱化处理主机与状态，输出可滚动复制，底部居中大号「关闭」按钮，左右为「重试」「复制」。
- 动态快捷方式可添加到桌面；通过 `CREATE_SHORTCUT` 供其他 App 的快捷方式选择器发现，也支持 `com.ashell.action.RUN_SHORTCUT` + `shortcut_id` 或 `ashell://shortcut/<ID>` 调用。

![快捷指令面板](docs/screenshots/02-shortcut-panel.png)

![外部快捷方式选择器](docs/screenshots/03-create-shortcut-picker.png)

![独立半屏执行小窗](docs/screenshots/04-shortcut-run-panel.png)

### ADB 圆盘遥控
- 快捷指令面板可新建「ADB 遥控」，绑定已保存的 ADB 设备并支持添加到桌面快捷方式。
- 运行时显示下半屏简化圆盘遥控器（与 SSH 命令快捷指令一致，点上半屏关闭）：上/下/左/右/确定、返回、主页通过 ADB `input keyevent` 发送，带震动反馈。
- 点「输入」弹出输入法，文字经 ADB `input text` 发送到目标设备；无线调试需要配对时会提示输入配对端口与配对码。
- ADB 连接在终端与遥控之间按设备地址复用，关闭界面后保持 30 分钟空闲自动断开。

### SSH 终端
- 多会话并发连接，点击标题切换或新增；xterm.js 渲染，支持调整字体、多行命令草稿、历史命令与快速命令。
- 终端全量文本选择框：默认全选，可拖动选区手柄精确选取任意片段并复制。
- 支持历史记录自动采集、与远端 shell history 合并去重；顶部工具栏在平板常显、在手机随键盘/回滚自动收起。

### 历史记录同步与编辑
- 终端输入执行的命令自动按会话记录到本机；点顶部「同步 history」可合并远端 shell history（支持 `history`、`fc -ln` 与 `$HOME` 下的 history 文件），按命令去重、保留真实执行时间与来源（本机 / 远端）和出现次数，形成时间线。
- 历史面板支持搜索、清空；每条命令可执行、填入命令行草稿、编辑后执行或存为快速命令。
- 命令行草稿可展开为多行编辑框，修改后一键执行，也支持从 SFTP 发送脚本填入草稿；快速命令面板可新建、编辑、删除和复用。
- 首页菜单可开启「自动同步 history」：开启后 SSH 会话在连接和断开时自动合并远端 history。

![会话历史命令与时间线](docs/screenshots/05-history-panel.png)

![历史命令操作菜单](docs/screenshots/06-history-actions.png)

![命令行草稿栏](docs/screenshots/07-command-draft.png)

![展开的多行草稿编辑](docs/screenshots/08-draft-expanded.png)

### SFTP 与文本编辑
- 终端直开 SFTP 浏览器：浏览、下载、上传、删除、重命名、新建目录，可浏览远端目录选择配置文件。
- 内置文本编辑器：GBK / UTF-8 读写与编码转换、撤销重做、全选复制粘贴、未保存关闭确认；编辑后可直接回填终端命令行。

### 端口转发
- 支持本地、远程与动态 SOCKS5 转发，规则随会话保存并在连接/重连时自动启动。
- 导入配置时解析 `[PortForwarding]` 段并关联到对应 SSH 会话。

### Telnet / ADB / 安卓本机终端
- 新建连接时可选择 SSH、Telnet、ADB 或安卓本机，均复用同一个交互式 xterm.js 终端（多标签并发、历史命令、快速命令、文本选择与复制），不再有独立 ADB 面板。
- Telnet 支持基础选项协商与窗口尺寸同步，登录账号密码在终端内交互输入，不保存明文凭据；快捷指令与 SFTP 仍仅适用于 SSH 会话。
- ADB 直连其他安卓设备的 `host:port`，使用 Shell v2 PTY 与窗口尺寸同步；RSA 密钥保存在本机，首次连接需在目标设备确认 USB 调试授权；无线调试需要配对时会弹出配对端口与配对码输入。
- 安卓本机通过 PTY 运行本机 `/system/bin/sh`，权限与 Ashell 应用相同，无需网络。

### 安全与隐私
- 会话凭据与主密码由 Android Keystore 加密保存在本机；主机密钥信任首次确认并记录；配置与命令输出不上传服务器。

## 构建

```powershell
.\build.ps1 debug      # 单元测试 + Debug APK
.\build.ps1 release    # 单元测试 + 本地签名 Release APK
```

需要 JDK 21 与 Android SDK 36，可通过 `JAVA_HOME` / `ANDROID_HOME` 指定路径。

## 免责声明

Ashell 是独立第三方项目，与 Mobatek SAS 无关联、未获其背书；MobaXterm® 是 Mobatek 的注册商标。仅用于导入你有权访问和使用的配置。软件按「现状」提供。

本项目由 AI（Tencent Hunyuan Hy）生成。
