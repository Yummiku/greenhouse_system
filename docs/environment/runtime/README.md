# 第14周外部采集交付的集成入口

2026-12-06合并时保留唐的运行入口和三份模板，将入口适配到已验收的client/external-puller，兼容Windows PowerShell 5。原提交188b503保留原始方案。

- pull-today.ps1转交同一个定时运行器，沿用文件锁、三指标汇总、日志、会话过期标记和失败退出码。默认每项最近10条，不宣称自动补齐全部历史。
- login-renew.ps1及renew-session.cmd转交现有Java同会话验证码登录入口；验证受保护数据查询后更新Cookie，不把账号密码拼入Cookie。登录后由下一轮计划任务采集，不启动并发补采。
- run-hidden.vbs转交主项目隐藏启动器，等待完成并传递退出码。沿用XM06-Testfood-Collector任务，不注册第二个GreenhousePullRealData任务。
- fetch-*.json是原始交付参考模板，不能直接作为已核实的本机配置。实际读取client目录内三份external-fetch-*.local.json，按实际绑定确认主键。

PowerShell入口可传ProjectRoot、Java；VBS可传Java路径。默认项目根目录从脚本位置推导，不固定E盘、端口或MySQL程序位置。入口不自动启动Tomcat，不读取数据库密码。现有两分钟任务保持原间隔。

暂停后补采可手动执行client/external-puller/run-once.cmd full，仍受配置时间窗和分页上限限制。按设备保存同步水位、多设备及跨日自动补采尚待实现，不能将兼容合入视为已完成。
