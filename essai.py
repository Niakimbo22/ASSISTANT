import subprocess,re,time,os
def sh(c,**k): return subprocess.run('adb shell '+c,shell=True,capture_output=True,text=True,timeout=60,**k).stdout
def photo(n):
    open(f'resultats/{n}.png','wb').write(subprocess.run('adb exec-out screencap -p',shell=True,capture_output=True).stdout)
def arbre(n):
    sh('uiautomator dump /sdcard/u.xml');x=sh('cat /sdcard/u.xml');open(f'resultats/{n}.xml','w').write(x);return x
def joue(p):
    u=re.search(r'userId=(\d+)|appId=(\d+)',sh(f'dumpsys package {p}'));
    return [l.strip()[:200] for l in sh('dumpsys audio').split('\n') if 'AudioPlaybackConfiguration' in l and 'state:started' in l]
log=open('resultats/bilan.txt','w')
def dire(*a): print(*a,flush=True);print(*a,file=log,flush=True)
pages=[l.split(':')[-1] for l in sh('run-as essai.page ls files').split()] or []
pages=sorted(p for p in sh('ls /data/data/essai.page/files').split() if p.endswith('.html'))
sh('am start -n com.android.chrome/com.google.android.apps.chrome.Main');time.sleep(12)
for m in re.findall(r'text="Non, merci"[^>]*?bounds="([^"]*)"',arbre('accueil')):
    k=eval(m.replace('][','],['));sh(f'input tap {(k[0][0]+k[1][0])//2} {(k[0][1]+k[1][1])//2}');time.sleep(3)
for app,cible in(('lecteur','com.android.htmlviewer'),('chrome','com.android.chrome')):
    for p in pages:
        sh('am force-stop com.android.htmlviewer');sh('am force-stop com.android.chrome');sh('logcat -c')
        r=sh(f'am start -S -W -n essai.page/.Prepare --es page {p} --es app {cible}')
        time.sleep(9);n=f'{app}-{p[:-5]}';photo(n+'-1');x=arbre(n)
        dire('==',n,re.findall(r'Status.*|Activity:.*',r))
        b=[(t,d,eval(k.replace('][','],['))) for t,d,k in re.findall(r'text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="([^"]*)"',x)]
        dire('noeuds',[(t or d) for t,d,_ in b if t or d][:40])
        cibles=[k for t,d,k in b if re.search(r'^(play|lire|écouter|ecouter)',(t or d).strip().lower())]
        dire('boutons',cibles)
        for i,k in enumerate(cibles[:2]):
            sh(f'input tap {(k[0][0]+k[1][0])//2} {(k[0][1]+k[1][1])//2}');time.sleep(1.8)
            dire('toucher',i,'son:',joue('x'));photo(f'{n}-t{i}')
        time.sleep(5);dire('apres 5 s son:',joue('x'));photo(n+'-fin')
        open(f'resultats/{n}-log.txt','w').write(subprocess.run('adb logcat -d | grep -iE "chromium|media|ffmpeg" | tail -60',shell=True,capture_output=True,text=True).stdout)
