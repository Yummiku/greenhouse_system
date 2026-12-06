# 外部数据定时同步

主说明见../../docs/environment/XM06-环境模块_外部真实数据接入复现步骤.md。

PowerShell 7中先手动运行（路径换成本人部署目录）：

```powershell
./pull-today.ps1 -ConfigDirectory '<本机配置目录>' -ClassesDirectory '<部署目录>/WEB-INF/classes' -JsonJar '<部署目录>/WEB-INF/lib/json.jar' -Java '<JDK17或以上>/bin/java.exe'
```

配置目录内使用external-fetch-temperature.local.json等命名，每份配置只映射一个指标及实际绑定设备。凭据路径可以相对配置文件。默认MaxRows=100000仍受pagination.max_pages及平台限制，先核对查询范围再运行，不是无上限抓取。

本人验证成功后，用Windows任务计划程序手动建立每10分钟一次的任务，使用有网络和文件访问权限的账号。不要并发启动多个相同配置目录的任务。脚本不会自动注册或修改现有任务。

状态为AUTH_REQUIRED时运行下面的验证码登录入口，或由本人浏览器正常登录后更新cookie_file；下一次执行恢复。状态文件不包含凭据。NO_DATA只说明本次取数为空，不证明设备在线，也不证明平台数据新鲜。退出0只说明取数/入库过程完成，外部采样时间另行核查。

## 验证码登录入口

ExternalSessionLogin现可代为获取验证码、提交登录、验证受保护的数据查询、写入cookie_file。使用同一个HttpClient和CookieManager完成全部请求；提交后的sessionid如有变化会保存更新后的值。人工只需输入图片内容，不必复制浏览器Cookie。登录失败、取消、网络错误或数据验证失败均保留旧Cookie，不自动反复试密码。此入口需人在终端运行；计划任务仍不等待验证码。

先重新编译Java源码，复制示例中的login配置到本人已核实的external-fetch*.local.json。source_url、请求参数、rows_path及分页映射必须真实有效，登录成功后会只读查询验证，并不上传数据。示例login字段仅适用于testfood；其他平台必须另行核实。登录、验证码及数据URL必须同源。

```powershell
./login-testfood.ps1 -Config '<本机external-fetch-temperature.local.json>' -ClassesDirectory '<部署目录>/WEB-INF/classes' -JsonJar '<部署目录>/WEB-INF/lib/json.jar' -Java '<JDK17或以上>/bin/java.exe'
```

在正常终端里按提示输入平台账号、密码（不回显），查看自动打开的图片并输入验证码。如果终端没有交互Console，先在当前终端进程设置GH_TESTFOOD_USERNAME和GH_TESTFOOD_PASSWORD，再运行；勿写入共享脚本或配置。-NoOpen只输出临时图片路径供手动查看。图片在提交前或取消时删除；输入错误需重新运行获取新图。需要看图的机器应具备桌面环境。

看到LOGIN_OK表示受保护的数据查询通过、Cookie文件已更新，下一轮pull-today.ps1读取新会话恢复采集。三份指标配置可指向同一个Cookie文件，无需各登录一次。只有AUTH_REQUIRED才运行此入口；网络或配置错误应按其原因处理。程序没有实现验证码自动识别，真实账号完整登录与实库联调仍需本人现场验收。

只在已确认无验证码且具有正常程序登录方式时配置form_login；勿直接把testfood切到该模式。示例配置不会包含任何用户名、密码、Cookie或采集密钥。

## 数据响应格式诊断

若输入验证码后数据查询返回非对象响应，程序区分EMPTY、JSON_ARRAY、QUOTED_TEXT和NON_OBJECT，并报告HTTP状态、Content-Type、字符数；这些都不能当成登录成功或没有采样。UTF-8 BOM会先被移除。可在本人配置加入diagnostic_file=testfood-response.local.txt，将异常响应正文前65536字符保存在本机，不保存请求凭据或响应头；文件可能包含业务信息，先本机核查，不公开整份响应。诊断文件和testfood-login.local.json已忽略。

设备标识本身不代表完整查询条件。登录验证示例仅作现场排查使用，真实日期/分页参数及响应路径仍应对照网页正常查询核对；不能把空响应强行转换为空数据数组来宣布登录或取数成功。

## 虚拟机没有PowerShell7时

可使用Windows自带powershell.exe运行configure-key.ps1（兼容5.1），用CMD运行run-once.cmd。在项目根目录执行：

```bat
powershell -NoProfile -ExecutionPolicy Bypass -File "client\external-puller\configure-key.ps1" -ProjectRoot "%CD%"
```

脚本从原web/WEB-INF/greenhouse.local.properties沿用已有collectorKey（有GH_COLLECTOR_KEY时优先），没有才生成。变更前备份到client/external-puller/local-backups，不打印密钥；同步写本机collector-key.txt。不更改数据库连接配置，不修改任务计划。Tomcat如有JVM -D覆盖，应另核对。之后重新构建/部署原Web应用并重启Tomcat，让本机配置生效。

填妥三份external-fetch-temperature/humidity/light.local.json后，run-once.cmd dry只读每项最近10条；run-once.cmd默认上传每项最多10条，输出各指标accepted/duplicated/rejected。一项失败则停止。run-once.cmd full按配置窗口尝试读取全部，仍受分页上限限制，不能宣称任意历史完整；首次验收先不用full。脚本本身不会启动定时任务。

三份配置应使用实际绑定的大棚/设备ID和业务编号，共用当前目录的platform-cookie.txt及collector-key.txt。设备名称是否带“模拟”不决定记录来源，只有真实平台读数才能标source=real；外部设备映射到演示棚不代表物理上安装在该棚。入库后分别核对记录来源、时间、单位与外部平台，再验收去重和定时运行。

## 每10分钟自动执行（当前虚拟机演示）

仅在手动入库与去重通过后，在虚拟机项目根目录运行：

```bat
powershell -NoProfile -ExecutionPolicy Bypass -File "client\external-puller\install-task.ps1" -ProjectRoot "%CD%"
```

生成任务XM06-Testfood-Collector，首次约1分钟后执行，此后每10分钟一次。当前Windows用户保持登录时运行，不保存Windows密码，不覆盖已有同名或GreenhousePullRealData任务。使用XML重复触发器（未设Duration时持续重复，见[微软文档](https://learn.microsoft.com/en-us/windows/win32/taskschd/repetitionpattern-duration)），IgnoreNew避免重叠；执行窗口隐藏，额外以文件锁避免同一项目的定时运行器并发。运行超时上限9分钟。-Preview仅生成本机任务XML，不注册任务。

scheduled-pull.ps1调用已经验收过的run-once.cmd，保留每个指标最近10条的行为，写scheduled-pull.log、scheduled-pull-status.json。status为RUNNING时仍在执行；OK说明三项有有效成功回执（也可能全部判重），不代表平台刚产生了新数据。NO_DATA不能作为取到新采样的证据。会话失效为AUTH_REQUIRED，保留上次成功时间并生成NEED_RELOGIN.txt，正常登录续期后下一轮自动恢复；不反复尝试验证码。网络或入库失败为FAILED，不误报成功。

保持虚拟机开机且Tomcat运行，本任务不自动启动第二套Tomcat。长期停机或断档超过最近10条覆盖的时间时，不能保证自动补齐历史，完整补采另验收。任务实际注册和虚拟机自动触发必须现场验证；本地测试只验证运行器与任务XML，不在主机注册任务。

注册后先不手动运行run-once.cmd，等约2分钟查看：

```bat
type client\external-puller\scheduled-pull-status.json
```

状态OK且rejected=0后，核对attempted_at为注册后的自动执行时间、采样列表及数字孪生的新采样；再等下一次约10分钟后的自动触发完成，确认attempted_at推进。必要时用schtasks /Query /TN "XM06-Testfood-Collector" /V /FO LIST查看任务。

暂停用schtasks /Change /TN "XM06-Testfood-Collector" /DISABLE，恢复用/ENABLE；移除任务可用schtasks /Delete /TN "XM06-Testfood-Collector"（保留系统确认提示）。暂停或删除任务不删除采样、Cookie、配置或日志。

## 自动采集时弹出蓝色窗口

旧任务直接启动PowerShell，部分Windows版本即使带WindowStyle Hidden仍可能闪出控制台。新安装入口使用run-scheduled-hidden.vbs，经wscript.exe隐藏启动PowerShell，并等待采集结束、返回退出码；日志和状态文件保持原样。

已有任务请在当前采集结束后，从项目根目录运行下面的更新命令，无需重新安装任务或部署Tomcat：

```bat
powershell -NoProfile -ExecutionPolicy Bypass -File "client\external-puller\hide-task-window.ps1" -ProjectRoot .
```

更新前备份原任务XML到local-backups，只更换启动入口，保留原触发时间、间隔（包括已改为两分钟的任务）、启用状态和Java路径。输出WINDOW_FIX_APPLIED后，等下一次自动触发，确认没有弹窗、scheduled-pull-status.json的时间推进且status为OK。若提示任务正在运行，等本轮结束再执行。本机只验证隐藏启动器及任务XML转换，虚拟机实际触发仍需现场核对。
