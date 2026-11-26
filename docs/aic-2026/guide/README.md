# 评审使用与操作说明

三页统一说明，采用精修答辩的瓷白、雾蓝与香槟金配色。PDF 与 Markdown 共用 `content.json`，覆盖 DeepSeek 推荐配置、手机操作、亲友协作、语音与源码构建。

字体与字号对齐同目录的佐证材料：微软雅黑，页边距 15.5 mm，标题 23.5 pt 粗体，正文 9.5 pt / 1.78，栏目标签 8.2 pt，页脚 7.1 / 8.2 pt。`assets/` 中的思源子集字体已不再使用，保留供追溯。

## 生成

```bash
python3 docs/aic-2026/guide/build.py
python3 docs/aic-2026/guide/build_fonts.py
node docs/aic-2026/guide/render.mjs
```

`build.py` 更新本目录 HTML 与正式目录中的 Markdown；`render.mjs` 使用 Chromium 导出正式 PDF，并检查文字边界与正文到页脚的距离。`build_fonts.py` 需要 fontTools 与系统 Noto Sans CJK 字体。离线子集字体与许可证保存在 `assets/`。

PDF 与 Markdown 统一命名为 `AIC-2026-86471901_能工智人_算法创新赛_AI+软件创新_评审使用与操作说明`，位于正式提交目录的“其他材料”内。

## 配置依据

2026-11-01 核对 DeepSeek [官方接口文档](https://api-docs.deepseek.com/)和[模型说明](https://api-docs.deepseek.com/quick_start/pricing)：OpenAI 格式根地址为 `https://api.deepseek.com`，推荐模型名称为 `deepseek-flash`，支持工具调用与图像输入。

应用字段与入口核对 `settings/ModelSettings.kt`、`settings/DeviceSettings.kt`、`settings/FamilySettings.kt` 和 `SessionController.kt`。完整提交说明见上层 `提交-省赛/README.md`。
