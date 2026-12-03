# 外部平台实时采集 · 运行说明

本目录是“外部平台真实数据 → 本系统入库”的运行脚本，配合 `src/greenhouse/environment/external/ExternalSamplePuller.java` 使用。
完整步骤见 `../XM06-环境模块_外部真实数据接入复现步骤.md`，本文件只说明脚本怎么跑。

## 一 文件

| 文件 | 作用 |
| --- | --- |
| `pull-today.ps1` | 采集主脚本：检查采集入口是否在跑（没跑就启动 Tomcat）→ 按指标逐个取数 → 提交入库 → 写日志；会话失效时标记“需要重新登录” |
| `login-renew.ps1` | 程序内登录：取登录页会话 → 取验证码图片 → 人工输入 4 位 → 提交登录 → 写回会话文件 → 自动补采一次 |
| `run-hidden.vbs` | 计划任务用它隐藏运行 `pull-today.ps1`，避免每次弹控制台窗口 |
| `renew-session.cmd` | 双击续期入口（调用 `login-renew.ps1`） |
| `fetch-temp.json` / `fetch-humid.json` / `fetch-light.json` | 三个指标的取数配置模板（Cookie 与采集凭据是占位符，需按本机填写） |

## 二 运行方式

采集不是“每次手工开命令行”，而是**Windows 计划任务每 5 分钟自动触发**：

```
计划任务（每 5 分钟）
  → wscript.exe //nologo run-hidden.vbs （隐藏运行，无窗口）
    → pwsh -File pull-today.ps1
      → 检查 8080，未启动则隐藏启动 Tomcat 并等就绪
      → 对三个指标分别：起止时间取“库中最后一条采样-10 分钟 ~ 当天 23:59:59”
      → java ExternalSamplePuller 读平台接口 → 提交 /api/environment/ingest
      → 结果写 pull-log.txt（new/dup/rej 计数）
```

注册命令：

```powershell
schtasks /Create /TN "GreenhousePullRealData" /SC MINUTE /MO 5 `
  /TR "\"C:\Windows\System32\wscript.exe\" //nologo \"<目录>\run-hidden.vbs\"" /F
```

## 三 需要的本机文件（都不进仓库）

| 文件 | 内容 | 来源 |
| --- | --- | --- |
| `platform-account.txt` | 第一行平台账号，第二行密码 | 项目负责人提供 |
| `platform-cookie.txt` | 登录后的会话 Cookie（由 `login-renew.ps1` 自动写入） | 程序登录后生成 |
| `collector_key.txt` | 本系统采集凭据，需与 `WEB-INF/greenhouse.local.properties` 的 `greenhouse.environment.collectorKey` 一致 | 自己生成 |

## 四 会话失效怎么办

1. 看 `pull-log.txt` 是否出现 `SESSION_EXPIRED`，或 `NEED_RELOGIN.txt` 是否存在；
2. 双击 `renew-session.cmd`，输入图片里的 4 位验证码，回车；
3. 程序自动登录、写回会话、并立即补采一次；标记文件自动删除，下一次计划任务继续用新会话。

> 平台登录强制图形验证码，所以这一步必须人工输入一次；其余步骤全自动。

## 五 已知限制

1. 数据来自网页登录会话，不是平台官方接口，会话过期需人工续期；
2. 平台数据约 2 分钟一条，采集每 5 分钟一次，属准实时，不是秒级；
3. 目前覆盖 1 台设备、3 个指标（空气温度、空气湿度、光照）；
4. 单批提交上限 200 条，脚本已按批拆分。
