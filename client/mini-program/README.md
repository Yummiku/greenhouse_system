# 大棚环境小程序（只读查询）

第15周小程序部分：登录、环境查询、趋势三个页面。只做查询，不提供写入。

## 一 导入

1. 打开微信开发者工具 → 导入项目 → 目录选 `client/mini-program`；
2. AppID 用本机已有的（`project.config.json` 里已填）；
3. 详情 → 本地设置 → 勾选“不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书”，因为后端是本机 HTTP。

## 二 登录页

- 服务地址默认 `http://127.0.0.1:8080/greenhouse_system`，可按实际改；
- 填账号密码后提交，登录成功会保存会话 Cookie 并跳到环境页；
- 若提示“登录已失效”，说明会话没拿到或已过期，重新登录一次。

## 三 环境查询页

- 顶部选大棚、选指标；
- 显示五个指标的最新值（`/api/environment?action=latest` 的 `cards`），读数偏旧的会标“读数较旧”；
- 下面是该指标最近 10 条记录（`list` 的 `items`）；
- “看趋势”进入趋势页。

## 四 趋势页

- 拉最近 24 小时的点（`trend` 的 `points`），用 canvas 2d 画折线，并列出明细。

## 五 接口与字段

| 用途 | 接口 | 取的字段 |
| --- | --- | --- |
| 登录 | `POST /user_center_servlet_action` | 响应头 Set-Cookie |
| 大棚列表 | `/api/environment?action=context` | `greenhouses[]` |
| 最新值 | `/api/environment?action=latest` | `cards[].sample.value`、`unit`、`stale` |
| 历史 | `/api/environment?action=list` | `items[].sample_time`、`value`、`unit` |
| 趋势 | `/api/environment?action=trend` | `points[].sample_time`、`value` |

## 六 待确认

1. 开发者工具的服务端口默认关闭，命令行（`cli.bat`）暂时驱动不了，需要手动打开：设置 → 安全设置 → 服务端口；
2. 真机预览要在同一局域网，服务地址改成电脑的局域网 IP，并把后端地址加进小程序的 request 合法域名，或保持“不校验”；
3. 后端目前是 HTTP + 会话 Cookie，正式上线需要 HTTPS 和域名备案。
