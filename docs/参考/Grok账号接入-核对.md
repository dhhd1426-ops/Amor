# Grok 账号接入：核对（2026-11-24）

没找到 xAI 面向第三方应用的官方开发文档，下面的细节来自开源实现，不是官方规范。还没在真账号上跑过。原型 `N2wWeu3rzPakdq6ctBHZQf`。

## 出处
- `x.ai/news/grok-opencode`（2026-05-21）：只说 SuperGrok / X Premium 套餐能在 OpenCode 里用。
- `github.com/stnly/pi-grok`（MIT，细节最全）
- `hermes-agent.nousresearch.com/docs/guides/xai-grok-oauth`
- `docs.openclaw.ai/providers/xai`
- 没读到：`x.ai/legal/terms-of-service` 对第三方客户端的说法。动手前要读。

## 谁能用
- SuperGrok，或绑定 X 账号上的 X Premium / Premium+（各家写法不一）。
- 官方点名接入的：OpenCode、Hermes、OpenClaw、Kilo、T3 Code。没有自助登记客户端的入口。

## 登录
- 认证服务器 `accounts.x.ai` / `auth.x.ai`，OAuth 2.0 + PKCE，有 OIDC discovery 和 JWKS（ID 令牌 ES256）。
- 默认设备码流程：要验证码 → 用户在浏览器填码同意 → 应用轮询换令牌。
- 也有回调方式：`http://127.0.0.1:56121/callback`。
- scope：`openid profile email offline_access grok-cli:access api:access conversations:read conversations:write`
- client_id 各家用的是 Grok CLI 的共用客户端，授权页可能显示 Grok Build；Amor 没法用自己的名字登记。

## 调用
- 套餐通道 `https://cli-chat-proxy.grok.com/v1`（把模型映射到套餐版本）；`api.x.ai/v1` 是按量计费。
- 格式：Responses API，流式、工具调用、推理可用。
- pi-grok 带的头：`x-grok-client-version`、`x-grok-client-mode`、`X-XAI-Token-Auth`、`x-authenticateresponse`（自称 grok-shell 0.2.101）。
- 模型列表 `GET cli-chat-proxy.grok.com/v1/models`。
- 令牌约 6 小时，到期前刷新。

## 额度
- `/user` 取用户 id → `/billing?format=credits` 返回百分比、已用/上限、档位。
