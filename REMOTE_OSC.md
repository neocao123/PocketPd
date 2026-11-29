# PocketPd OSC 远程操作手册（REMOTE_OSC.md）

> 远程调试/遥控功能的权威参考。功能由 v349-v353（0.18.45-0.18.49）交付，
> 本文供后续远程作曲、主从机遥控、自动化测试借鉴。
> 最后更新：2026-11-29（backrooms-dreamcore 远程作曲实战后）。

## 一、总览

- **传输**：复用既有 UDP OSC 桥（`runtime/OscBridge.kt`），监听端口
  = 设置 `osc.in.port`（默认 **8000**），出站目标 = `osc.out.host:osc.out.port`。
- **保留命名空间**：`/pocketpd/…` 由 app 自己拦截分发（`runtime/RemoteControl.kt`），
  不透传给 pd；其余地址照旧转发 `[r <addr>]`。
- **安全模型**：总开关 `remote.enabled`（默认**关**，关时命名空间原样透传
  pd，零回归）；每条命令**首参 = 配对码**（`remote.code`，时序安全比对；
  未过码静默丢弃，无应答 oracle）；码为空拒绝武装（设置页校验 + 调度器
  双保险）；需 `osc.in.enabled` 同时开启（共用同一监听 socket）。
- **环回**：补丁经 `[r OSC]` 发 `/pocketpd/*` 同样被本地分发（同一套过码），
  永不发往网络——主从机同一代码路径。
- **console 自动推送**：`console.osc.enabled` 开启后，每条 console 行自动推
  `/pocketpd/console <行>` 到出站目标（单向遥测，不涉码）。电脑端一个
  UDP 监听（如 `osc_ctl.py <port> listen`）即可持续收到。

## 二、命令表（地址 = /pocketpd/<cmd>，首参恒为配对码）

| 命令 | 参数（码后） | 应答（发回包源地址） |
|---|---|---|
| `/pocketpd/hello` | — | `/pocketpd/info <mode> <patchName>` |
| `/pocketpd/mode` | `edit` \| `run` \| `lock` \| `unlock` | `/pocketpd/ok mode <state>`；走 OSD 徽章同一 applyOsdMode 路径 |
| `/pocketpd/patch/get` | — | `/pocketpd/patch/chunk <i> <n> <text…>`（UTF-8 安全 1400B 分块） |
| `/pocketpd/patch/set` | 补丁全文（一个 string） | 非 EDIT 先自动切回 EDIT → parse+换 doc → `/pocketpd/ok patch <state>`；重建仍延迟到下次 RUN 入口（音频不背后重启） |
| `/pocketpd/patch/new` | [name] | 全新空文档；name 预指派 PatchStore 目标文件（保存时落盘） |
| `/pocketpd/patch/save` | [name] | 就地保存；新文档/只读示例按 name 存副本；应答含落盘绝对路径 |
| `/pocketpd/console/get` | — | 最近 50 行 `/pocketpd/console <行>` 突发 |

- 过码后的未知地址 → `/pocketpd/error unknown '<cmd>'`；未过码 → 静默。
- RUN/LOCK 下收到 patch/set：**自动先切回 EDIT 再应用**（批准的设计）；
  需要 RUN 才能听时再发一次 mode run。
- 一个完整作曲循环：`new <名>` → `set <全文>` → `save` → `mode run`。

## 三、host 端工具（零依赖）

`C:/Temp/pd-diff/osc_ctl.py`：裸 UDP OSC 1.0 编解码。
`C:/Temp/pd-diff/backrooms_gen3.py`：**结构化补丁生成器**（对象表+按名连线，
索引机器分配——手写 #X connect 索引极易错位，一律走生成器）。

```bash
python -I osc_ctl.py <设备IP> 9100 <码> hello
python -I osc_ctl.py <设备IP> 9100 <码> mode run
python -I osc_ctl.py 9000 listen        # 收 console 推送
```

## 四、远程作曲工作流与教训（逐条血泪，务必遵守）

1. **生成器产出，禁止手写索引**：对象表 + 按名连线由脚本分配
   `#X connect` 索引；交付前跑 io 审计器（outlet/inlet 越界 + 重复线检查）。
2. **msg 必须 `#X msg x y 内容;`**：生成器曾把 msg 发成 `#X obj … msg 1`
   ——pd 没有 "msg" 类，全是死盒子（0.18.48 实测翻车）。
3. **所有 metro 必须 loadbang 起动**（用户明令）：loadbang → metro in0。
4. **远程补丁不放 `#X text`**：app 会话构建器把 text 计入对象索引，
   其后所有 connect 错位（线全歪）。注释写进生成器，不进补丁。
5. **子 pd 避免**（用户明令，视觉差）：全部平面单画布。
6. **复杂库避免**（用户明令）：核心对象优先。已实证不可用：
   `crusher~`（内部多行 expr 损坏）、`bl.*` 家族（依赖同损 brickwall~）、
   `drive~`（裸调需大量创建参数）。`adsr~` 可用但创建期报 $1/$2 探参错
   （无害）。
7. **runtime 陷阱（pd 0.57test1 实测）**：
   - `line~` **不收 list**（"expected 'signal' but got 'list'"）——斜坡包络
     用 `sig~`(开关) + `lop~`(平滑) 门控替代；
   - **带 float 参数的标量 `+~ 0.9 / *~ 0.35` 第二入口 = floatinlet（控制）**，
     信号线接进去被 ignored 且静音（"audio signal outlet connected to
     nonsignal inlet"）——需要信号调制时用裸 `+~`（双口全信号）+ `sig~` 直流基座；
   - `delread~/delwrite~` 可用（delread~ 入口为控制浮点，非信号口）；
   - `$1/$2 argument out of range` ×2 与 `nonsignal inlet` ×1-2 为**会话管线
     既有噪声**（3 盒最小补丁对照实验实证，与补丁内容无关）。
8. **`#X connect` 审计器必跑**：outlet/inlet 越界、重复线清零再交付
   （0.18.48 曾因 7 条错位线把直流灌进延迟线 = 用户听到的杂音）。
9. **trigger 时序**：右出口先发火——音符要在包络触发前到位（`t b a` 音符
   在右，非 `t a b`）。
10. **布局**：纵向流（io 口在上下，连线垂直）；块状矩阵（如马尔可夫网格）
    单独成块；对象不叠。

## 五、验证清单（每次远程交付）

- [ ] `set`/`save`/`run` 全 ok，save 应答含落盘路径
- [ ] console/get：`connection failed` = 0、`couldn't create` = 0
- [ ] （已知无害残留：`$1/$2 out of range` ×2、`nonsignal inlet` ×1-2
  = 管线既有噪声）
- [ ] 试听确认音色/织体符合预期
- [ ] 声音不对时：先 `patch/get` 拉回设备上的实际文本比对，别凭记忆猜

## 六、主从机展望

同一套命令即主从协议：主机把 `patch/set` 全文 + `mode` 命令发往从机
IP:8000（数据 = 同一份补丁文本）；console 推送 = 从机→主机的状态回传。
配对码每机一码，`hello` 做发现与保活。
