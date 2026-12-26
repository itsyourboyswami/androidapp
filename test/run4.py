"""Many photos at once: originals have to go in groups while the rest is still being squeezed, also when Stop is tapped."""
import subprocess,time,shutil,os,tempfile
from PIL import Image,ImageEnhance
from playwright.sync_api import sync_playwright
D=tempfile.mkdtemp(); src=D+'/p'; os.mkdir(src); im=Image.open('/home/claude/fixture/b_gem.jpg').convert('RGB'); N=34
for i in range(N): ImageEnhance.Brightness(im).enhance(.7+i*.02).save(f'{src}/{i:02}.jpg',quality=92)
s=subprocess.Popen(['java','-cp','/tmp/jt','com.pankajkc.rgbmix.TestServer',src,D+'/o','app/lib/x86_64/librgbmix.so'],stdout=open('/tmp/s4.log','w')); time.sleep(2)
with sync_playwright() as p:
    b=p.chromium.launch(); pg=b.new_page(viewport={'width':390,'height':844}); er=[]; pg.on('pageerror',lambda e:er.append(str(e)))
    try:
        pg.goto('http://127.0.0.1:8123/ui/index.html'); pg.wait_for_selector('.cell'); pg.evaluate("S.told=true;Native.manage()"); time.sleep(.5); pg.evaluate("sheet.hidden=true")
        for stop in (13,0):
            pg.evaluate("S.sel=S.photos.map(p=>p.id).filter((x,i)=>%s);go('jpg')"%('i<17' if stop else 'i>=17')); seen=set()
            while pg.evaluate("S.screen")=='squeezing':
                seen.add(len(os.listdir(src)))
                if stop and pg.evaluate("S.results.length")>=stop: pg.click('[data-do=stop]'); break
                time.sleep(.1)
            time.sleep(1.5); g=len(os.listdir(D+'/o/gallery')); print('stopped early' if stop else 'to the end','| originals left while running',sorted(seen,reverse=True),'| now',len(os.listdir(src)),'originals,',g,'new, together',len(os.listdir(src))+g,'of',N,'|',pg.evaluate("[S.left,S.moved]"))
        print('errors',er)
    finally: b.close(); s.kill()
