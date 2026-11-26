"""Render the unmodified v19 film with the isolated v21 appearance layer."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
ROOT=Path(__file__).resolve().parents[1]

def run(args):
    subprocess.run([str(x) for x in args],cwd=ROOT,check=True)

def digest(p):
    with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()

def stream_hash(p,stream):
    return subprocess.check_output(['ffmpeg','-v','error','-i',str(p),'-map',stream,'-c','copy','-f','hash','-hash','sha256','-'],text=True).strip()

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',default='out/review/fusion-v21-v19-style-only')
    parser.add_argument('--frames-ready',action='store_true')
    a=parser.parse_args();out=(ROOT/a.output).resolve();out.mkdir(parents=True,exist_ok=True)
    if (out/'delivery.json').exists():raise RuntimeError('Completed delivery exists; choose another output path.')
    baseline=ROOT/'out/review/fusion-v19-blender';original=baseline/'fusion-v19-blender.mp4'
    baseline_hash=digest(original)
    if baseline_hash!=json.loads((baseline/'delivery.json').read_text())['sha256']:raise RuntimeError('Original v19 delivery hash differs.')
    source=ROOT/'quality/v19/src';snapshot=baseline/'source'
    source_hashes={str(p.relative_to(source)):digest(p) for p in source.rglob('*') if p.is_file()}
    for name,h in source_hashes.items():
        if digest(snapshot/name)!=h:raise RuntimeError('v19 source changed: '+name)
    if not a.frames_ready:
        run(['node','render/quality_v21_contract.mjs',ROOT/'tmp/quality-v21-contract'])
        run(['node','render/frames.mjs','--entry','quality/v21/index.html','--software-canvas','--duration','196','--fps','60','--workers','2','--render-scale','2','--quality','96','--out',out/'frames'])
    contract=json.loads((ROOT/'tmp/quality-v21-contract/contract.json').read_text())
    preflight=json.loads((ROOT/'tmp/quality-v21-check-4k/check.json').read_text())
    if not contract['passed'] or not preflight['passed'] or preflight['renderer']['render']!=[3840,2160]:raise RuntimeError('Preservation contract or native 4K preflight failed')
    frames=sorted((out/'frames').glob('f*.jpg'))
    if [p.name for p in frames]!=['f'+str(i).zfill(6)+'.jpg' for i in range(11760)]:raise RuntimeError('Incomplete frame sequence')
    final=out/'fusion-v21-v19-style-only.mp4'
    if final.exists():raise RuntimeError('Partial MP4 exists; inspect it before retrying.')
    run(['ffmpeg','-y','-hide_banner','-loglevel','warning','-stats','-framerate','60','-start_number','0','-i',out/'frames/f%06d.jpg','-i',original,'-map','0:v:0','-map','1:a:0','-map_metadata','1','-frames:v','11760','-vf','scale=1920:1080:flags=lanczos:in_range=pc:out_range=tv,format=yuv420p','-c:v','libx264','-preset','medium','-crf','17','-pix_fmt','yuv420p','-color_range','tv','-g','120','-c:a','copy','-t','196','-movflags','+faststart',final])
    run(['ffmpeg','-v','error','-xerror','-i',final,'-f','null','-'])
    info=json.loads(subprocess.check_output(['ffprobe','-v','error','-show_streams','-show_format','-of','json',str(final)]))
    v=next(s for s in info['streams'] if s['codec_type']=='video');audio=next(s for s in info['streams'] if s['codec_type']=='audio')
    assert (v['width'],v['height'],v['avg_frame_rate'],int(v['nb_frames']))==(1920,1080,'60/1',11760)
    assert len(info['streams'])==2 and abs(float(info['format']['duration'])-196)<.025
    assert abs(float(audio['start_time']))<.001
    assert stream_hash(final,'0:a:0')==stream_hash(original,'0:a:0')
    assert digest(original)==baseline_hash
    for name,h in source_hashes.items():assert digest(source/name)==h
    shutil.copytree(ROOT/'quality/v21',out/'source/quality/v21',dirs_exist_ok=True)
    shutil.copytree(ROOT/'quality/v19/src',out/'source/quality/v19/src',dirs_exist_ok=True)
    shutil.copytree(ROOT/'quality/v19/assets',out/'source/quality/v19/assets',dirs_exist_ok=True)
    shutil.copytree(ROOT/'assets/family',out/'source/assets/family',dirs_exist_ok=True)
    for name in ['package.json','package-lock.json']:
        shutil.copy2(ROOT/name,out/'source'/name)
    shutil.copytree(ROOT/'tmp/quality-v21-check-4k',out/'preflight-4k',dirs_exist_ok=True)
    shutil.copytree(ROOT/'tmp/quality-v21-contract',out/'animation-contract',dirs_exist_ok=True)
    for name in ['CREDITS.txt','PIANO-LICENSE.txt']:shutil.copy2(baseline/name,out/name)
    shutil.copy2(ROOT/'docs/fusion-v21-v19-style-only.md',out/'treatment.md')
    (out/'v19-source-hashes.json').write_text(json.dumps(source_hashes,indent=2)+'\n')
    (out/'style-source-hashes.json').write_text(json.dumps({str(p.relative_to(ROOT/'quality/v21')):digest(p) for p in (ROOT/'quality/v21').rglob('*') if p.is_file()},indent=2)+'\n')
    validation={'passed':True,'full_av_decode_passed':True,'duration_seconds':196,'resolution':[1920,1080],'render_resolution':[3840,2160],'fps':60,'frames':11760,'baseline_version':19,'baseline_mp4_unchanged':True,'v19_source_files_unchanged':len(source_hashes),'original_animation_functions_unchanged':True,'animation_state_comparisons':len(contract['comparisons']),'canvas_draw_comparisons':len(contract['comparisons']),'style_off_pixel_identical_comparisons':len(contract['pixelChecks']),'audio_bitstream_identical':True,'audio_reencoded':False,'typography_content_and_layout_unchanged':True,'opacity_visibility_and_depth_settings_unchanged':True,'scope':'Only background shading, rendered RGB palette, surface roughness/clearcoat, light colors and bloom appearance change.'}
    (out/'validation.json').write_text(json.dumps(validation,ensure_ascii=False,indent=2)+'\n')
    delivery={'status':'complete','version':21,'baseline':19,'file':str(final.relative_to(ROOT)),'duration_seconds':196,'resolution':[1920,1080],'render_resolution':[3840,2160],'fps':60,'frames':11760,'bytes':final.stat().st_size,'sha256':digest(final),'v19_sha256':baseline_hash,'validation':'validation.json','completed_at':datetime.now(timezone.utc).isoformat()}
    (out/'delivery.json').write_text(json.dumps(delivery,ensure_ascii=False,indent=2)+'\n');print(json.dumps(delivery,ensure_ascii=False),flush=True)

if __name__=='__main__':main()
