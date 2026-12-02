# 外部数据定时同步

主说明见../../docs/environment/XM06-环境模块_外部真实数据接入复现步骤.md。

PowerShell 7中先手动运行（路径换成本人部署目录）：

```powershell
./pull-today.ps1 -ConfigDirectory '<本机配置目录>' -ClassesDirectory '<部署目录>/WEB-INF/classes' -JsonJar '<部署目录>/WEB-INF/lib/json.jar' -Java '<JDK17或以上>/bin/java.exe'
```

配置目录内使用external-fetch-temperature.local.json等命名，每份配置只映射一个指标及实际绑定设备。凭据路径可以相对配置文件。默认MaxRows=100000仍受pagination.max_pages及平台限制，先核对查询范围再运行，不是无上限抓取。

本人验证成功后，用Windows任务计划程序手动建立每10分钟一次的任务，使用有网络和文件访问权限的账号。不要并发启动多个相同配置目录的任务。脚本不会自动注册或修改现有任务。

状态为AUTH_REQUIRED时由本人正常登录、输入验证码并更新cookie_file；下一次执行恢复。状态文件不包含凭据。NO_DATA只说明本次取数为空，不证明设备在线，也不证明平台数据新鲜。退出0只说明取数/入库过程完成，外部采样时间另行核查。

只在已确认无验证码且具有正常程序登录方式时配置form_login；勿直接把testfood切到该模式。示例配置不会包含任何用户名、密码、Cookie或采集密钥。
