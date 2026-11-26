# 2026-10-27 真机日志问题修复

范围：针对 10 月 27 日的 17 次运行修复现有实现，沿用现有模块和执行循环。

| 问题 | 本次处理 |
|---|---|
| 照片中的 IP 被当成日期 | 日期检查合法性及完整边界；版本号和 IP 不再拆成日期；缺少文字依据但有截图时交给视觉复核，明确矛盾仍拒绝 |
| `G 3 5 0 8` 与 `G3508` 不匹配 | 按完整车次编号归一化，保留字母前缀；车次时间绑定到对应记录，翻到其他车次不使已读记录失效 |
| 农行轮播导致稳定入口失效 | 支持重新识别文字节点及实际点击容器；保留同一行的业务上下文，不把远处广告当目标身份；旧坐标仍须版本一致 |
| 字号预览冒充生效 | 调整任务回读 Android 的 `font_scale` / `screen_brightness`，本地核对前后实际值与方向 |
| 身份认证产生副作用 | 更新安装、申领、协议同意、NFC 和清理最终确认交还本人；普通查看入口仍可继续 |
| 支付宝整页被隐藏但原因不清 | 区分隐私排除和验证页面的提示。支付宝原有默认排除继续生效，本次不宣称已经读通医保余额 |
| 找眼镜连续翻多个 App | 提示先确认可用防丢能力；每次用户交互之间最多探索 4 个新应用，继续或补充信息后获得新一段有界预算 |
| 不完整任务被当成完成 | 核验请求包含原始目标和真实回答；明确的停止回答直接暂停；本人完成步骤不再归为助手执行记录矛盾，也不触发自动重试 |
| 日志丢失及用量漏记 | 新任务开始清日志，运行中不再清空；仅在暂停/收尾导出完整对话；交互式采集等待本人步骤；保留续办前记录、实际模式与返回模型，统计包含核验请求及用量 |

验证：96 项相关 Kotlin 回归通过，0 失败、0 跳过；记录器 7 项 Python 单测通过；Android Debug APK 构建及 JVM harness 编译通过。

本次 Kotlin 检查范围为 EvidenceCheckTest、ScreenActionGuardTest、RunReviewRegressionTest、MechanicalFirstReviewerTest、OpenAiStreamTest、OutcomeCheckTest、ActionEffectTest、ActionObservationTest、AgentSelfEvidenceTest、AgentLoopCancellationTest、ContextBudgetTest。使用 `:core:test --tests com.yinling.core.<类名>` 指定以上类，构建任务为 `:app:assembleDebug :harness:compileKotlin`，均使用 `--offline --console=plain`。

记录器验证命令：`python3 -m unittest discover -s tasks -p 'test_*.py' -v`。

尚未安装本次 APK 或重新运行真机任务。第三方应用的实际页面、点击时序及语义核验效果仍需真机确认；旧运行及其人工真值未作为新版本通过记录。
