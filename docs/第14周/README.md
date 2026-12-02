# 第14周：蓝色展示规范 + 驾驶舱指标 + 日志接入（肖泽亮）

本目录是第14周的交接文档，随代码一起进仓库，换成别人接手时按本目录读就能继续。

## 本周产出对应指导书

| 指导书步骤 | 产出 | 对应文档 |
|---|---|---|
| 1 | 蓝色展示样式 + 一页示例 | `../../web/assets/admin/layout/css/tech-blue.css`、`../../web/maintain/dashboard/style_guide.jsp` |
| 2 | 说明各模块怎么接入 | `蓝色展示规范接入指南.md`（引入步骤、组件写法、自检清单） |
| 3 | 驾驶舱指标登记，接通大棚/设备，采样报警标未接入 | `指标接入清单.md` |
| 4 | 日志接入关键业务写操作 | `日志接入说明.md` |
| 5 | 与包对接任务消息提醒，复测停用接收人与消息隔离 | `消息联调记录.md` |
| 6 | 两个驾驶舱改用蓝色规范 | `../../web/maintain/dashboard/my_dashboard.jsp`、`integration.jsp` |
| 7 | 微信入口兼容与日志输出测试 | `微信入口兼容与日志输出测试.md` |

## 本目录文档

| 文档 | 内容 |
|---|---|
| `蓝色展示规范接入指南.md` | 谁能用、三步怎么引、组件代码、颜色令牌、数据规则、自检清单、常见问题 |
| `指标接入清单.md` | 每个指标负责人、数据来源、统计口径、核对结果 |
| `日志接入说明.md` | `WriteAuditFilter` 覆盖范围、`web.xml` 注册、4 步验证 |
| `消息联调记录.md` | 与包屹恒的任务消息提醒约定、停用接收人、消息隔离复测 |
| `微信入口兼容与日志输出测试.md` | 微信入口登录与日志落库检查项 |
| `自测结果.md` | 编译、脚本语法、JSP 配平、`MetricTest` 结果 |
| `剩余项与风险.md` | 未接入项、未实测项、合入时要盯的点 |
| `给组长的最小更新清单.md` | 改了哪些公共文件、SQL 顺序、合并注意 |
| `截图清单.md` | 上线前要补拍的 5 张图及要点（截图本身不入库） |

## 代码与 SQL 位置

- 源码按仓库原路径存放，不在本目录：`src/greenhouse/dashboard/`、`src/greenhouse/log/service/`、`web/maintain/dashboard/`、`web/assets/admin/layout/css/tech-blue.css`
- 菜单脚本：`../../sql/64_tech_style_menu.sql`（菜单 603，公共菜单最终由戴锦晨统一合入）

## 关键地址

- 展示规范示例页：`/maintain/dashboard/style_guide.jsp`
- 个人驾驶舱：`/maintain/dashboard/my_dashboard.jsp`
- 集成驾驶舱：`/maintain/dashboard/integration.jsp`（仅角色1）
- 样式文件：`/assets/admin/layout/css/tech-blue.css?v=20261201`
- 接口：`/api/dashboard?action=my|integration`

## 状态说明

代码已提交并推送，分支 `feature/w12-messages`；PR 为 #6，GitHub 显示可合并。

PR 的目标分支 `main` 已前进到 `999ebb1`，本地工作区仍停在第13周基线，如后续出现冲突按 GitHub 提示在本地先合并再推。
