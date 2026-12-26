import subprocess,time,shutil,os,glob,tempfile,piexif
from PIL import Image
from playwright.sync_api import sync_playwright
D=tempfile.mkdtemp(); src=D+'/photos'; out=D+'/out'; os.mkdir(src); M='/tmp/metaVSPk/'
for f in ('a_turn.jpg','b_heic.heic','c.png','e_motion.jpg','h_clear.png','k_none.jpg'): shutil.copy(M+f,src)
shutil.copy('/home/claude/real/14_1000010491.jpg',src+'/m_phone.jpg'); n0=set(os.listdir(src)); before=sum(os.path.getsize(f) for f in glob.glob(src+'/*'))
srv=subprocess.Popen(['java','-Dfresh=1','-cp','/tmp/jt','com.pankajkc.rgbmix.TestServer',src,out,'app/lib/x86_64/librgbmix.so'],stdout=open('/tmp/srv3.log','w'),stderr=subprocess.STDOUT); time.sleep(2); errs=[]
shot=lambda n:pg.screenshot(path=f'/tmp/shots/{n}.png')
def gps(f): e=piexif.load(f); return (e['0th'].get(272),e['Exif'].get(36867),e['GPS'].get(2),e['0th'].get(274))
with sync_playwright() as p:
    b=p.chromium.launch(); pg=b.new_context(viewport={'width':360,'height':640},device_scale_factor=2,has_touch=True,is_mobile=True).new_page(); pg.on('pageerror',lambda e:errs.append(str(e)))
    try:
        pg.goto('http://127.0.0.1:8123/ui/index.html'); pg.wait_for_selector('.welcome'); time.sleep(.5)
        for n in (1,2,3): shot(f'w{n}'); pg.click('[data-do=onward]')
        shot('w4'); print('agree locked:',pg.is_disabled('[data-do=agree]'),'| back works:',pg.evaluate("App.back()"),pg.evaluate("S.page")); pg.click('[data-do=onward]'); pg.click('.accept label'); shot('w5'); print('after tick:',not pg.is_disabled('[data-do=agree]')); pg.click('[data-do=agree]'); pg.wait_for_selector('.cell'); pg.wait_for_selector('#sheet:not([hidden])'); shot('w6'); pg.click('[data-do=manage]'); time.sleep(.5); pg.click('[data-do=settings]'); time.sleep(.3); shot('w7'); print('managed:',pg.evaluate('S.managed')); pg.evaluate("App.back()"); pg.evaluate("Native.no()")
        def run(ids,mode):
            pg.evaluate("S.sel=%s;S.cur=0;adjust()"%ids); pg.wait_for_function("$('#total')&&$('#total').textContent",timeout=60000); pg.evaluate("m=>{S.jpg=m;Native.setting('jpg',m)}",mode=='tojpg'); pg.wait_for_function("['Squeezed','Original kept'].includes($('#state').textContent)",timeout=60000); time.sleep(.3); shot('r_'+mode); print('meter:',pg.inner_text('.sizes').replace('\n',' ')); pg.click('[data-do=squeeze]'); pg.wait_for_selector('.done',timeout=120000); time.sleep(1)
        run("['m0','m1','m3']",'tojpg'); shot('r_kept'); print('answered no   :',sorted(os.listdir(src))==sorted(n0),'gallery',os.listdir(out+'/gallery'),'|',pg.inner_text('.note')); pg.evaluate("Native.yes()"); pg.click('[data-do=remove]'); time.sleep(1); shot('r_gone'); print('then yes      :',sorted(n0-set(os.listdir(src))),'|',pg.inner_text('.note')); print('   labels',pg.inner_text('.res').replace('\n',' '))
        for f in sorted(glob.glob(out+'/gallery/*')): print('  ',os.path.basename(f),os.path.getsize(f),gps(f),Image.open(f).size)
        pg.click('[data-do=sharedone]'); pg.wait_for_selector('#sheet',state='hidden',timeout=60000); time.sleep(4)
        run("['m2','m4','m5','m6']",'torgm'); shot('r_rgm'); print('rgm           :',sorted(os.listdir(src)),'|',sorted(f for f in os.listdir(out) if f.endswith('.rgm')),'|',pg.inner_text('.res').replace('\n',' '))
        pg.click('[data-do=library]'); time.sleep(.6); shot('r_lib'); i=pg.evaluate("S.lib.findIndex(x=>x.name=='c.rgm')"); pg.click(f'.cell >> nth={i}'); pg.wait_for_selector('#state',state='hidden',timeout=30000); pg.click('[data-do=shareone]'); time.sleep(.3); shot('r_share'); pg.click('[data-do=togallery]'); pg.wait_for_selector('#sheet',state='hidden',timeout=60000); print('back to photo :',gps(out+'/gallery/c.jpg'),Image.open(out+'/gallery/c.jpg').size)
        pg.evaluate("library();Native.list()"); time.sleep(.5); n=pg.evaluate("S.lib.length"); print('jpg view',end=' '); i=pg.evaluate("S.lib.findIndex(x=>x.name=='a_turn.jpg')"); pg.click(f'.cell >> nth={i}'); pg.wait_for_selector('#state',state='hidden',timeout=30000); print('ok')
        pg.evaluate("library()"); pg.click('[data-do=adopt]'); time.sleep(1.5); print('add files     :',n,'->',pg.evaluate("S.lib.length"),pg.inner_text('#toast'))
    finally: print('errors',errs); srv.kill(); b.close()
print(open('/tmp/srv3.log').read().count('Exception'),[l.strip()[:200] for l in open('/tmp/srv3.log') if 'SHARE' in l or 'REPLACED' in l]); sh=glob.glob(out+'/cache/work/share/*.jpg'); print('shared copy has place?',[gps(f)[:3] if 'exif' in Image.open(f).info else 'no details' for f in sh])
