import subprocess,time,sys,os,urllib.request
from playwright.sync_api import sync_playwright
E=sys.argv[1] if len(sys.argv)>1 else '/tmp/eng'
import shutil; shutil.rmtree('/tmp/pout',ignore_errors=True); shutil.rmtree('/tmp/ph',ignore_errors=True); shutil.copytree('/home/claude/fixture','/tmp/ph')
srv=subprocess.Popen(['java','-cp','/tmp/jt','com.pankajkc.rgbmix.TestServer','/tmp/ph','/tmp/pout',E],stdout=open('/tmp/srv.log','w'),stderr=subprocess.STDOUT); time.sleep(2)
def shot(n): pg.screenshot(path=f'/tmp/shots/{n}.png')
os.makedirs('/tmp/shots',exist_ok=True); errs=[]
with sync_playwright() as p:
    b=p.chromium.launch(); cx=b.new_context(viewport={'width':390,'height':844},device_scale_factor=2,has_touch=True,is_mobile=True); pg=cx.new_page(); pg.on('pageerror',lambda e:errs.append(str(e))); pg.on('console',lambda m:errs.append(m.text) if m.type=='error' else 0)
    try:
        pg.goto('http://127.0.0.1:8123/ui/index.html'); pg.wait_for_selector('.cell'); time.sleep(.5); pg.evaluate("sheet.hidden=true;S.told=true;S.jpg=S.move=false;Native.setting('jpg',false);Native.setting('move',false)"); time.sleep(2)
        for i in (0,1,3): pg.click(f'[data-photo=m{i}]')
        shot(1); pg.click('[data-do=adjust]'); t=time.time(); pg.wait_for_selector('.meter:not(.wait)',timeout=60000); print('meter live after',round(time.time()-t,1)); shot('2a')
        def exact(q=None): pg.wait_for_function("document.querySelector('#state').textContent.match(/^(Squeezed|Original kept)$/)",timeout=60000); time.sleep(.5)
        read=lambda:pg.evaluate("['#score','#was','#now','#off','#total','#state','#qn'].map(s=>document.querySelector(s).textContent)")
        print('guess',read()); exact(); print('exact',read(),round(time.time()-t,1)); shot('2b')
        t=time.time(); pg.evaluate("q=>{const e=document.querySelector('#q');e.value=q;e.dispatchEvent(new Event('input'))}",62); print('drag 62',read()); exact(); print('exact',read(),round(time.time()-t,1)); shot('2c')
        pg.click('#zoom'); time.sleep(.3); pg.mouse.move(195,150); pg.mouse.down(); pg.mouse.move(90,120,steps=5); pg.mouse.up(); shot('2d'); print('zoomed',pg.inner_text('#zoom'),'cut',pg.evaluate("stage.cut"))
        pg.click('#zoom'); pg.mouse.move(195,150); pg.mouse.down(); pg.mouse.move(300,150,steps=5); pg.mouse.up(); print('line moved to',round(pg.evaluate("stage.cut"),2))
        pg.click('[data-strip="2"]'); exact(); print('small photo at 62',read()); shot('2e')
        pg.evaluate("q=>{const e=document.querySelector('#q');e.value=q;e.dispatchEvent(new Event('input'))}",40); pg.click('[data-strip="1"]'); time.sleep(.2); pg.click('[data-strip="0"]'); time.sleep(.1); pg.click('[data-strip="1"]'); exact(); print('fast switching ok',read())
        pg.click('[data-do=back]'); pg.click('[data-do=all]'); pg.click('[data-do=all]'); pg.click('[data-do=adjust]'); pg.wait_for_selector('.meter:not(.wait)',timeout=60000); shot('2f'); t=time.time(); pg.click('[data-do=squeeze]'); pg.wait_for_function("S.results.length==2",timeout=60000); shot(3); pg.wait_for_selector('.done',timeout=90000); print('squeezed 8 in',round(time.time()-t,1)); time.sleep(1); shot(4); print(pg.inner_text('.done')[:400].replace('\n',' | '))
        pg.click('[data-do=sharedone]'); time.sleep(.3); shot(7); pg.click('[data-do=jpg]'); pg.wait_for_selector('#sheet',state='hidden',timeout=60000)
        pg.click('[data-do=library]'); time.sleep(1); shot(5); pg.click('.cell >> nth=1'); pg.wait_for_selector('#state',state='hidden',timeout=30000); time.sleep(.6); shot(6); pg.click('[data-do=next]'); pg.wait_for_selector('#state',state='hidden',timeout=30000); pg.click('[data-do=shareone]'); pg.click('[data-do=rgm]'); time.sleep(1)
        # stop in the middle, then a missing file, then a file from another app
        print('back',[pg.evaluate("App.back()") for _ in range(4)],pg.evaluate("S.screen")); pg.click('[data-do=all]'); pg.click('[data-do=adjust]'); time.sleep(.3); pg.click('[data-do=squeeze]'); time.sleep(1.5); pg.click('[data-do=stop]'); time.sleep(.5); print('after stop',pg.evaluate("S.screen"),pg.evaluate("S.results.length"))
        n=[f for f in os.listdir('/tmp/pout') if f.endswith('.rgm')]; print(n); pg.evaluate("App.on({on:'x'})"); pg.evaluate("library();Native.list()"); time.sleep(.7); before=pg.evaluate("S.lib.length"); [os.remove('/tmp/pout/'+f) for f in n if f.startswith('c')]; i=pg.evaluate("S.lib.findIndex(x=>x.name.startsWith('c'))"); pg.click(f'.cell >> nth={i}'); time.sleep(1); print('missing',before,'->',pg.evaluate("S.lib.length"),pg.inner_text('#toast'),pg.evaluate('S.screen'))
        pg.evaluate("Native.foreign('/tmp/n1.rgm')"); pg.wait_for_selector('#state',state='hidden',timeout=30000); time.sleep(.5); shot(8); pg.click('[data-do=shareone]'); pg.click('[data-do=jpg]'); pg.wait_for_selector('#sheet',state='hidden',timeout=60000); pg.evaluate("Native.foreign('/tmp/ph/d_build.jpg')"); time.sleep(1); print('jpg given as rgm ->',pg.evaluate('S.screen'))
        pg.set_viewport_size({'width':360,'height':640}); pg.evaluate("S.sel=['m0','m1'];adjust()"); exact(); shot('s1'); pg.evaluate("done()"); shot('s2')
    finally:
        print('page errors',errs); srv.kill(); b.close()
print(*[l.strip()[:220] for l in open('/tmp/srv.log') if 'SHARE' in l or 'Exception' in l or 'error' in l],sep='\n')
