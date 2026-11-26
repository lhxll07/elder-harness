# 2026AIC 参赛材料

当前省赛提交材料更新于2026-11-01，上传入口见[省赛目录](提交-省赛/README.md)。

## 总决赛阶段（2026-12-03—05，东南大学九龙湖校区）

2026-11-25 公示：本队参赛编号 **AIC-2026-86471901** 晋级总决赛（拟获奖名单序号 145，等级“待总决赛评定”）。总决赛官方通知、附件 1 赛程、附件 2 安全承诺书与拟获奖名单已归档到[总决赛目录](总决赛-2026-12/)，行动清单见[README-总决赛行动清单](总决赛-2026-12/README-总决赛行动清单.md)。

## 当前材料

| 材料 | 可编辑源 | 输出 |
|---|---|---|
| 方案书 | [主文档DOCX](作品方案-国一精修稿-补节合并版-2026AIC-AI+软件创新.docx) | 同名PDF，85页 |
| 佐证材料 | [佐证DOCX](佐证材料-2026AIC.docx) | 同名PDF，14页 |
| 精修答辩 | [HTML入口](deck-polished-20261031/html/index.html) | [17页答辩PDF](deck-polished-20261031/银龄智办-答辩精修版-20261031.pdf) |
| 演示视频 | `../../video/docs/fusion-v19-blender.md` | `../../video/out/review/fusion-v19-blender/fusion-v19-blender.mp4`，196秒 |

方案书DOCX为提交正文的编辑入口。[Markdown整理稿](作品方案-Gemini整理稿.md)及 `docs/作品方案-国一精修稿-补节合并版.md` 保留正文参考与图源。报告图片位于 `figures/gemini/`。

统一[使用与操作说明HTML](guide/guide.html)与Markdown由 `guide/content.json` 生成；正式文件位于提交目录的“其他材料”，推荐使用DeepSeek官方API。正式报告命名为“技术报告.pdf”（保留参赛编号前缀）。

## 验证记录

- [20位老人实地试用CSV](experiments/老人试用记录表-2026-10.csv)与[逐人记录](experiments/老人试用记录表-2026-10.md)：17人“有帮助”、2人“没什么用”、1人“还不如不用”；保留五维交互观察、试用模式与陪同方式。
- [25项真机同机验证](experiments/真机同机对照-2026-10-27.md)与[终点原表](../testing/ours-vs-xiaobu-2026-10-27.csv)：逐项记录系统操作、小布结果和本人接手步骤。
- `experiments/raw/`：技术验证原始输出。[文献导航](refs/README.md)收录论文与统计来源。

## 导出与构建

修改主文档后使用 `export_pdf.py` 刷新目录域并导出PDF，随后检查分页、表格和目录：

```bash
/usr/bin/python3 docs/aic-2026/export_pdf.py \
  docs/aic-2026/作品方案-国一精修稿-补节合并版-2026AIC-AI+软件创新.docx \
  docs/aic-2026/作品方案-国一精修稿-补节合并版-2026AIC-AI+软件创新.pdf
```

`build_report.py` 与 `build_evidence.py` 支持从结构化材料生成文档。当前精修文档通过DOCX直接编辑维护。答辩使用本地HTML、图片及字体，经Chromium打印为PDF。

`evidence-editorial/` 保存佐证的排版审阅方案，输出位于 `提交前操作/`。`deck/`、`deck-v2/`、`deck-image-v1/`、`deck-image-v2/` 保存早期答辩源。

## 提交与归档

- `提交-省赛/`：正式文件夹、同名ZIP、平铺核对件与校验清单。
- `提交前操作/`：队长操作说明、报名填写草稿及承诺书模板。
- `提交-校赛/`：校赛阶段归档材料。
- `archive/`：早期正文与规划资料。

正式文件替换后同步更新校验清单与ZIP。
