# TODO — 悬置中的未解决问题（看板）

> 2026-11-28 应用户要求建立："把目前几个没解决的问题先写个文档，做成
> to do list，先悬置"。每条注明现状、已收口部分、下一步手段。
> 动手前先按 AGENTS.md 规则通读对应弧线的 CHANGELOG（弧线终点为现状）。

## 1. synth~ 无声（v344/0.18.40 后仍存在）

- **状态**：文件级真凶已定案（见条目 6）——GM800 上的 synth~.pd 于
  2026-11-25 11:05 被覆写为内联摊平版，`pd-$0-clone` 子画布消失，
  重建链寻址落空 → 静音。v346 装机 + VERSION 150 重提取已恢复逐字节
  一致的原版（md5 `1c21efc5…` 实证）。**出声复测交用户**；若复测仍
  无声，剩余疑点回到原位（见下）。
- **已收口**（勿重查）：
  - clone 目标文件 `synth.voice.template.pd` 已补发（v341/0.18.37，双 ABI）；
  - 模板内 `else/-` 前缀盒子创建失败已修（v338 放宽 + v342 slibs 根目录
    重武装 + v344 物化）；
  - 发送型重建消息 `$1/$2` 空展开已物化（v344/0.18.40）：会话文本证实
    得到 `clone -do synth.voice.template 4`，不再是空 clone；
  - 静态接线逐条核对完整（keyboard relay → guts → route → sum~ → dac~）。
- **剩余疑点**（仅当复测仍无声）：`[pd init]` 链触发时序 + keyboard
  list 经 mono-poly（else/router selector 分支）→ clone 分发的
  **运行时消息流**。
- **下一步手段**（已提出、待批）：在 ship 的 synth~.pd 副本三个关键点
  （`[pd route]` 入口 / mono-poly 出口 / clone 分发前）加临时 `[print]`，
  Slibs.VERSION bump 一次；按一个键即从 console 看到音符死在哪一段；
  定位后出修复轮并拆打印（v332/v343 探针先例：探针→一次复测→拆除）。

## 2. mov.rms~ 已注册却间歇失败

- **状态**：用户明令悬置。
- **事实**：`setup_mov_rms_tilde` 符号已导出、已注册、文件在盘；
  偶发 `_ couldn't create`（灰显）。影响面已缩至独立 else/norm~
  （norm~ 模板内同款对象无恙）。
- **下一步手段**（未批）：复现现场抓 verbose loader 轨迹，比对
  成功/失败两次的查找路径差异。

## 3. 探针拆除轮

- **状态**：等用户确认后单独出轮。
- **内容**：v343 的 `PdBase.setVerbose(true)` + `PocketPd.PdVerbose`
  logcat 专用通道；v335 起的 createFailuresThisOpen 汇总行。按先例
  "探针→一次复测→拆除"，确认无用后移除，Slibs.VERSION 无关（纯 Kotlin）。

## 4. 52 死行清理轮（待批）

- **状态**：待批，须单独一轮（触碰构建期生成链）。
- **内容**：
  - 编译 else 的 Extra/Aliases 进 farm（复活 `lb`——insert.pd 在用，
    其余 51 行为别名/同址死行）；
  - `core_classes.txt` 从真实 .dynsym 导出重生成（现名单含历史残留）；
  - farm 符号链接清单同步收缩。
- **风险**：core_classes.txt 由 build_slibs.py 增量生成，手工改动会被
  下次构建冲掉——须改生成器而非产物。

## 5. `r -,` 类垃圾桩的生成机制本体

- **状态**：已消化——v340 修了污染源头（atomMeta bound() 把粘连
  `,`/`;` 的 token 当真名），桩不再产生。
- **备注**：仅当未来其他路径再生成同类桩时，才需要修桩生成器自身的
  命名转义；届时先查 echo-relay 腿的命名链路。

## 6. app 写回路径可覆写 slibs 提取树（synth~ 静音的文件级真凶，未修）

- **状态**：新发现（2026-11-28 装机 md5 对比实锤），待批修复轮。
- **证据**：GM800 `files/slibs/else/synth~.pd` mtime 2026-11-25 11:05
  （晚于 v341 提取 15 小时），内容 = 会话内联签名：`#N canvas …
  \$0-clone 0;` 声明行消失、内部盒子摊平进 `$0-guts`、两条
  outlet splice 直连线（`2 0 3 0` / `2 0 4 0`）。上游原版 md5
  `1c21efc5…`，坏版 `d271c499…`。
- **推断**：某次"保存"动作把**内联后的会话画布**沿其来源路径写回了
  slibs 提取树（内联本身零缺陷——上游桌面同样内联；缺陷是"内联结果
  被写回源文件"）。重复风险：用户再在打开库抽象来源的会话上保存一次
  即复发。
- **候选修复方向**（未批不动手）：保存路径判定——目标落在 slibs
  提取树内则拒绝/转向另存为；或保存时以会话源文件为准而非抽象来源。
  需先考古"保存"弧线的 CHANGELOG 确认写回机制的具体入口。

## 7. 盒子尺寸对齐桌面 pd（help 重叠）— 悬置（v346/v347 已回退）

- **状态**：**未解决**，用户明令暂时悬置（2026-11-28）。v346/v347
  两轮触碰"盒内排版冻结令"（AGENTS.md 新增永久规则）：宽度公式变更
  连带移动多端口盒子的 io 口、窄盒又改变文字截断行为——被用户判定
  违规，0.18.44 已把 objRect 四分支 + zoomToFit **逐字回退到 v345
  已验收几何**（哈希核验 IDENTICAL）；省略号清除（用户明令）保留。
- **已确立的事实**（勿重查）：纵向几何早已是 pd font-12 列（BOX_H 22
  ≈ fontheight 16+3+2、atom guiHeight 20 = 16+4、CHAR_UNIT 7 =
  fi_width）；跑偏的只有宽度 padding（对象 +24、msg +34 vs pd
  LMARGIN+RMARGIN = 4）与注释 400 钳（pd 为自然宽度，钳短致字形溢进
  邻列）。0.57 依据：g_rtext.c rtext_formattext / g_text.c 边距常量。
- **结构性矛盾（未来动手前必须先请用户裁决）**：io 口按盒宽均匀展开，
  "对齐宽度"必然移动多端口盒子的 io 口——与"io 小矩形口不许动"直接
  冲突。候选路线：
  - (a) io 口位置与盒宽解耦（要动 portRectPatch = 冻结区本体，须先批）；
  - (b) 用户接受"多端口盒子 io 口随宽度移动、但矩形尺寸/样式不变"；
  - (c) 最小子集：只动注释钳制/atom 等不牵动 io 口的分支。
  任何一条都先提方案再动手，不得随其他轮携带。

## 7.5 远程作曲管线发现（2026-11-29，待批清理轮）

- **vendored porres 抽象损坏实证**：crusher~（内部多行 expr 损坏）与
  bl.* 全家族（依赖同损的 brickwall~——coeficientes/biquad~/expr
  $f1..$f9 链）在会话内不可用；drive~ 裸调必需 9 个创建参数。
  修复方向：换实现或修抽象，单独一轮。
- **会话管线既有噪声**（对照实验实锤）：3 盒最小补丁（osc~→dac~）同样
  产生 `$1/$2 argument out of range` ×2 与 `audio signal outlet
  connected to nonsignal inlet (ignored)` ×2-8——来自
  buildInteractiveSession 自身生成的管线，与用户补丁内容无关。
  定位后可在管线清理轮一并消除。
- **作曲纪律（用户 2026-11-29 明令）**：远程作曲避免子 pd（视觉差）、
  metro 必须 loadbang 起动、尽量避免复杂库（核心对象优先）；
  trigger 时序注意右先左后（音符要在包络触发前到位：t b a 而非 t a b）；
  交付前逐条 connect 对照对象 io 表机审（本次审计脚本抓出 2 条越界死线）。
