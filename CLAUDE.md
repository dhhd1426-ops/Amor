# 给 Claude 的说明

回复用中文。最新代码在 `check` 分支（默认分支是 `setup`）：`git fetch origin check`，在它最新的提交上改。

**只读两样**：[`docs/规矩.md`](docs/规矩.md)（每次都读，很短），加上下表里和这次任务对得上的那一篇。其余不要读。

| 这次要动的 | 读 |
|---|---|
| 任何 Compose 界面、弹层、键盘、配色 | [`docs/界面.md`](docs/界面.md) |
| 聊天、记忆、世界书、用量页、对话列表 | [`docs/聊天与记忆.md`](docs/聊天与记忆.md) |
| 顶上长条、定时任务、常驻后台、桌宠、备份、更新、出门也能连 | [`docs/后台.md`](docs/后台.md) |
| 控制台（GPT、Grok 账号套餐） | [`docs/控制台.md`](docs/控制台.md) |
| 壁纸 | [`docs/壁纸.md`](docs/壁纸.md) |
| 内置浏览器（标签页、盾牌、连接隐私） | [`docs/浏览器.md`](docs/浏览器.md) |
| 沙箱（Ubuntu、跑命令、八个文件工具） | [`docs/沙箱.md`](docs/沙箱.md) |
| 找书下书、书源（Legado 格式） | [`docs/找书.md`](docs/找书.md) |
| 手机操控（读屏、点按、悬浮胶囊、确认卡） | [`docs/手机操控.md`](docs/手机操控.md) |
| 做网页原型 | [`docs/原型.md`](docs/原型.md) |
| 推送、编译、发安装包 | [`docs/发包.md`](docs/发包.md) |

条目不够用时，在 `docs/归档/问题指南-全文.md` 里 `grep` 关键词，只看命中的那几行，不要通读。`HANDOFF.md`、`claude-handoff/NATIVE-APP.md` 是网站时期的旧来历，平时不读。

新踩的坑：往对应那一篇里加一行，一条一行。不写交接文档，不往 claude.ai 项目里放文档。
