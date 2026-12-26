import subprocess,time,shutil
from playwright.sync_api import sync_playwright
shutil.rmtree('/tmp/pout2',ignore_errors=True); shutil.rmtree('/tmp/ph2',ignore_errors=True); shutil.copytree('/home/claude/fixture2','/tmp/ph2')
srv=subprocess.Popen(['java','-cp','/tmp/jt','com.pankajkc.rgbmix.TestServer','/tmp/ph2','/tmp/pout2','app/lib/x86_64/librgbmix.so','ask'],stdout=open('/tmp/srv2.log','w'),stderr=subprocess.STDOUT); time.sleep(2); errs=[]
with sync_playwright() as p:
    b=p.chromium.launch(); pg=b.new_context(viewport={'width':360,'height':640},device_scale_factor=2,has_touch=True,is_mobile=True).new_page(); pg.on('pageerror',lambda e:errs.append(str(e)))
    try:
        ok=lambda:pg.wait_for_function("document.querySelector('#state').textContent.match(/^(Squeezed|Original kept)$/)",timeout=90000)
        pg.goto('http://127.0.0.1:8123/ui/index.html'); pg.wait_for_selector('.empty'); time.sleep(.5); pg.evaluate("S.told=true"); pg.screenshot(path='/tmp/shots/t1.png'); pg.click('[data-do=library]'); time.sleep(.4); pg.screenshot(path='/tmp/shots/t2.png'); pg.evaluate("App.back()"); pg.click('[data-do=allow]'); pg.wait_for_selector('.cell')
        pg.click('[data-photo=m0]'); pg.evaluate("App.on({on:'photos',access:'some',items:S.photos})"); pg.screenshot(path='/tmp/shots/t3.png'); t=time.time(); pg.click('[data-do=adjust]'); pg.wait_for_selector('.meter:not(.wait)',timeout=90000); print('12MP meter',round(time.time()-t,1)); ok(); print('12MP picture',round(time.time()-t,1),pg.inner_text('.sizes').replace('\n',' ')); time.sleep(.4); pg.screenshot(path='/tmp/shots/t4.png')
        t=time.time(); pg.click('[data-do=squeeze]'); pg.wait_for_selector('.done',timeout=90000); print('saved',round(time.time()-t,1)); pg.click('[data-do=again]')
        pg.click('[data-photo=m1]'); pg.click('[data-do=adjust]'); pg.wait_for_selector('.photos',timeout=30000); print('big:',pg.inner_text('#toast'))
        for i in (2,3): pg.click(f'[data-photo=m{i}]')
        pg.click('[data-do=adjust]'); ok(); time.sleep(.4); pg.screenshot(path='/tmp/shots/t5.png'); pg.click('[data-strip="1"]'); ok(); print('tiny',pg.inner_text('.sizes').replace('\n',' '))
        pg.click('[data-do=squeeze]'); pg.wait_for_selector('.done',timeout=60000); print(pg.inner_text('.res').replace('\n',' '))
        pg.evaluate("Native.foreign('/etc/passwd')"); time.sleep(1.5); print('bad file:',pg.evaluate('S.screen'),pg.inner_text('#toast')); pg.evaluate("Native.foreign('/nope.rgm')"); time.sleep(1); print('no file:',pg.inner_text('#toast'))
        for sc in ('adjust','view','photos'): print(sc,pg.evaluate("document.documentElement.scrollWidth"))
    finally: print('errors',errs); srv.kill(); b.close()
