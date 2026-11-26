#!/usr/bin/env python3
"""Subset installed Noto Sans CJK SC fonts for the offline guide."""
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools import subset
HERE=Path(__file__).resolve().parent
text=(HERE/'guide.html').read_text()+(HERE/'content.json').read_text()+''.join(chr(i)for i in range(32,127))+'使用与操作说明能工智人'
(HERE/'assets').mkdir(exist_ok=True)
for weight in ['Regular','Medium']:
 font=TTFont('/usr/share/fonts/noto-cjk/NotoSansCJK-'+weight+'.ttc',fontNumber=2)
 options=subset.Options();options.desubroutinize=True;options.name_IDs=['*'];options.name_legacy=True;options.name_languages=['*']
 sub=subset.Subsetter(options=options);sub.populate(text=text);sub.subset(font)
 font.save(HERE/'assets'/('Guide-'+weight+'.otf'))
print('Offline guide fonts prepared')
