#pragma once
// 板子內建控制頁：狀態、各輸出開關、即時 log
// 資料來源：GET /status（JSON，每秒）、GET /log?from=N（文字，每 0.5 秒）、POST /cmd（送序列埠同樣的指令）
// WiFi 設定：GET /wifi（狀態）、POST /wifi（ssid、pass 表單欄位）、GET /scan（202 掃描中、200 清單）
#include <Arduino.h>

static const char PAGE[] PROGMEM = R"HTML(<!doctype html>
<html lang="zh-Hant"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>植物燈控制板</title>
<style>
:root{--bg:#f4f5f2;--card:#fff;--fg:#1d211c;--mute:#6b7168;--line:#dde0da;--acc:#2d6a4f;--acc2:#d8efe2;
--warn:#b7791f;--bad:#b42318;--logbg:#14161a;--logfg:#d6d9d2;color-scheme:light}
@media (prefers-color-scheme:dark){:root{--bg:#121412;--card:#1b1e1b;--fg:#e6e8e3;--mute:#9aa096;--line:#2c302b;
--acc:#52b788;--acc2:#1f3a2c;--warn:#e0a84a;--bad:#f0645a;--logbg:#0b0c0e;color-scheme:dark}}
*{box-sizing:border-box}
body{margin:0;font:14px/1.45 system-ui,-apple-system,"Segoe UI","Noto Sans TC",sans-serif;background:var(--bg);color:var(--fg)}
header{display:flex;align-items:center;gap:10px;padding:10px 16px;border-bottom:1px solid var(--line);background:var(--card);position:sticky;top:0;z-index:2}
header h1{font-size:16px;margin:0;flex:1}
.dot{width:9px;height:9px;border-radius:50%;background:var(--bad);display:inline-block}
.dot.on{background:var(--acc)}
#conn{font-size:12px;color:var(--mute)}
main{display:grid;grid-template-columns:minmax(300px,420px) 1fr;gap:16px;padding:16px;height:calc(100vh - 49px)}
.col{display:flex;flex-direction:column;gap:12px;overflow:auto;min-height:0}
.card{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:12px 14px}
.card h2{font-size:12px;font-weight:600;color:var(--mute);margin:0 0 8px;letter-spacing:.04em}
.stats{display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
.stat{padding:6px 0}
.stat b{display:block;font-size:20px;font-weight:600;font-variant-numeric:tabular-nums}
.stat span{font-size:12px;color:var(--mute)}
.badge{display:inline-block;padding:1px 8px;border-radius:99px;font-size:12px;font-weight:600;background:var(--acc2);color:var(--acc)}
.badge.bad{background:color-mix(in srgb,var(--bad) 15%,transparent);color:var(--bad)}
.badge.warn{background:color-mix(in srgb,var(--warn) 18%,transparent);color:var(--warn)}
.row{display:flex;align-items:center;gap:10px;padding:8px 0;border-top:1px solid var(--line)}
.row:first-of-type{border-top:0}
.row .name{width:64px;font-weight:600}
.row .val{width:52px;text-align:right;font-variant-numeric:tabular-nums;color:var(--mute)}
.row input[type=range]{flex:1;accent-color:var(--acc)}
.row .grow{flex:1;display:flex;gap:6px;align-items:center;flex-wrap:wrap}
input[type=number],input[type=text]{width:90px;padding:6px 8px;font:inherit;background:var(--bg);color:var(--fg);border:1px solid var(--line);border-radius:6px}
button{padding:6px 12px;font:inherit;font-weight:600;border:1px solid var(--line);border-radius:6px;background:var(--card);color:var(--fg);cursor:pointer}
button.pri{background:var(--acc);border-color:var(--acc);color:#fff}
button.stop{background:var(--bad);border-color:var(--bad);color:#fff}
button:disabled{opacity:.45;cursor:not-allowed}
.sw{position:relative;width:44px;height:24px;border-radius:99px;background:var(--line);border:0;padding:0;flex:none}
.sw::after{content:"";position:absolute;top:3px;left:3px;width:18px;height:18px;border-radius:50%;background:#fff;transition:left .15s}
.sw.on{background:var(--acc)}.sw.on::after{left:23px}
.hint{font-size:12px;color:var(--mute)}
.logcard{display:flex;flex-direction:column;min-height:0;flex:1;padding:0;overflow:hidden}
.logbar{display:flex;gap:8px;align-items:center;padding:8px 12px;border-bottom:1px solid var(--line);flex-wrap:wrap}
.logbar h2{margin:0;flex:1}
#log{flex:1;margin:0;padding:10px 12px;overflow:auto;background:var(--logbg);color:var(--logfg);
font:12px/1.4 ui-monospace,Consolas,"Cascadia Mono",monospace;white-space:pre-wrap;word-break:break-all}
form{display:flex;gap:6px;padding:8px 12px;border-top:1px solid var(--line)}
form input{flex:1;width:auto!important}
form.wf{display:block;padding:0;border:0}
form.wf input[type=text],form.wf input[type=password]{flex:1;min-width:120px}
form.wf input[type=checkbox]{flex:none}
input[type=password]{padding:6px 8px;font:inherit;background:var(--bg);color:var(--fg);border:1px solid var(--line);border-radius:6px}
#wSt{white-space:pre-line}
.wlist{display:flex;flex-wrap:wrap;gap:6px;padding:0 0 8px}
.wlist:empty{display:none}
.wlist button{font-weight:400;font-size:12px;padding:3px 8px}
@media (max-width:760px){main{grid-template-columns:1fr;height:auto;padding:12px}.col{overflow:visible}
.logcard{height:60vh}.stats{grid-template-columns:repeat(3,1fr)}}
</style></head><body>
<header><span class="dot" id="dot"></span><h1>植物燈控制板</h1><span id="conn">連線中…</span></header>
<main>
<div class="col">
  <section class="card">
    <h2>狀態</h2>
    <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:8px">
      <span class="badge" id="bPd">12V</span>
      <span class="badge" id="bWater">水位</span>
      <span class="badge" id="bMode">模式</span>
      <span class="badge warn" id="bTest" hidden>測試中</span>
    </div>
    <div class="stats">
      <div class="stat"><b id="sT">--</b><span>溫度 °C</span></div>
      <div class="stat"><b id="sRh">--</b><span>濕度 %RH</span></div>
      <div class="stat"><b id="sWater">--</b><span>水位 mV</span></div>
    </div>
    <div class="hint" id="sMisc"></div>
  </section>

  <section class="card">
    <h2>控制</h2>
    <div class="row"><span class="name">自動模式</span><div class="grow"><button class="sw" id="swAuto"></button>
      <span class="hint">手動操作任何輸出會切到手動</span></div></div>
    <div class="row"><span class="name">LED</span><input type="range" id="rLed" min="0" max="100" step="5"><span class="val" id="vLed">0%</span></div>
    <div class="row"><span class="name">風扇</span><input type="range" id="rFan" min="0" max="100" step="5"><span class="val" id="vFan">0%</span></div>
    <div class="row"><span class="name">霧化</span><div class="grow"><button class="sw" id="swMist"></button>
      <input type="number" id="nFreq" min="100000" max="120000" step="100"><span class="hint">Hz</span>
      <button id="bFreq">設定</button></div></div>
    <div class="row"><span class="name">馬達</span><div class="grow">
      <input type="number" id="nPump" min="1" max="30" value="5" style="width:64px"><span class="hint">秒</span>
      <button class="pri" id="bPump">抽水</button><button id="bPumpStop">停止</button>
      <span class="hint" id="pumpLeft"></span></div></div>
    <div class="row"><span class="name">水位門檻</span><div class="grow">
      <input type="number" id="nThresh" min="1" max="3300" step="10"><span class="hint">mV</span>
      <button id="bThresh">設定</button><button id="bWaterNow">立即量測</button></div></div>
  </section>

  <section class="card">
    <h2>測試</h2>
    <div class="row"><div class="grow">
      <span class="hint">LED 10→100% 各 2 秒，再霧化</span>
      <input type="number" id="nTest" min="1" max="60" value="10" style="width:64px"><span class="hint">秒</span>
      <button class="pri" id="bTestRun">開始測試</button></div></div>
    <div class="row"><div class="grow">
      <button id="bSweep">頻率掃描 104–106kHz</button>
      <span class="hint">約 25 秒，期間網頁不會更新</span></div></div>
    <div class="row"><div class="grow">
      <button class="stop" id="bOff" style="flex:1">全部關閉</button></div></div>
  </section>

  <section class="card">
    <h2>WIFI</h2>
    <div class="hint" id="wSt">讀取中…</div>
    <form class="wf" id="wf">
      <div class="row"><span class="name">名稱</span><div class="grow">
        <input type="text" id="wSsid" maxlength="32" autocomplete="off" autocapitalize="off" spellcheck="false">
        <button type="button" id="wScan">掃描</button></div></div>
      <div class="wlist" id="wList"></div>
      <div class="row"><span class="name">密碼</span><div class="grow">
        <input type="password" id="wPass" maxlength="63" autocomplete="new-password">
        <label class="hint"><input type="checkbox" id="wShow"> 顯示</label></div></div>
      <div class="row"><div class="grow">
        <button class="pri" id="wSave">儲存並連線</button>
        <span class="hint">只支援 2.4GHz；開放網路密碼留空</span></div></div>
      <div class="hint" id="wMsg"></div>
    </form>
  </section>
</div>

<section class="card logcard">
  <div class="logbar"><h2>LOG</h2>
    <label class="hint"><input type="checkbox" id="follow" checked> 自動捲動</label>
    <button id="bClear">清畫面</button><button id="bStatus">status</button></div>
  <pre id="log"></pre>
  <form id="f"><input type="text" id="c" placeholder="指令，例如 led 50、mist 1、help" autocomplete="off"><button class="pri">送出</button></form>
</section>
</main>
<script>
const $=id=>document.getElementById(id);
let pos=0,logFail=0,st={},busy=0;
function send(cmd){cmd=String(cmd).trim();if(!cmd)return;busy=Date.now();
  fetch('/cmd',{method:'POST',body:cmd}).then(()=>setTimeout(pollStatus,150));}

// ---- log ----
async function pollLog(){
  try{const r=await fetch('/log?from='+pos);const t=await r.text();pos=+r.headers.get('X-Next');logFail=0;
    if(t){const L=$('log'),atEnd=L.scrollHeight-L.scrollTop-L.clientHeight<40;L.textContent+=t;
      if(L.textContent.length>300000)L.textContent=L.textContent.slice(-200000);
      if($('follow').checked||atEnd)L.scrollTop=L.scrollHeight;}
  }catch(e){logFail++;}
  setTimeout(pollLog,logFail?2000:500);
}

// ---- 狀態 ----
function badge(el,text,cls){el.textContent=text;el.className='badge'+(cls?' '+cls:'');}
function setIfIdle(el,v){if(document.activeElement!==el&&!el.dragging)el.value=v;}
function fmt(v,d){return v==null?'--':v.toFixed(d);}
function render(s){
  st=s;
  badge($('bPd'),s.pd?'12V 到位':'12V 未到位',s.pd?'':'bad');
  badge($('bWater'),s.water?'有水':'沒水',s.water?'':'bad');
  badge($('bMode'),s.auto?'自動模式':'手動模式',s.auto?'':'warn');
  $('bTest').hidden=!s.test;if(s.test)$('bTest').textContent='測試中：'+s.test;
  $('sT').textContent=fmt(s.temp,1);$('sRh').textContent=fmt(s.rh,1);$('sWater').textContent=s.waterMv;
  const up=s.uptime,h=Math.floor(up/3600),m=Math.floor(up/60)%60;
  $('sMisc').textContent=`開機 #${s.boot}・運行 ${h}h${m}m・AHT20 ${s.aht?'OK':'未連線'}・WiFi ${s.rssi?s.rssi+' dBm':'熱點模式'}・可用記憶體 ${Math.round(s.heap/1024)}KB`;
  $('swAuto').classList.toggle('on',s.auto);
  setIfIdle($('rLed'),s.led);$('vLed').textContent=s.led+'%';
  setIfIdle($('rFan'),s.fan);$('vFan').textContent=s.fan+'%';
  $('swMist').classList.toggle('on',s.mist);
  setIfIdle($('nFreq'),s.freq);setIfIdle($('nThresh'),s.thresh);
  $('pumpLeft').textContent=s.pump?`運轉中，剩 ${s.pumpLeft} 秒`:'';
  const noPd=!s.pd,noWater=!s.water;
  ['rLed','rFan'].forEach(k=>$(k).disabled=noPd);
  $('swMist').disabled=noPd||(noWater&&!s.mist);$('bPump').disabled=noPd||noWater;
  $('bTestRun').disabled=noPd;$('bSweep').disabled=noPd||noWater;
  $('bTestRun').textContent=s.test?'中止測試':'開始測試';
}
async function pollStatus(){
  try{const r=await fetch('/status');render(await r.json());$('dot').classList.add('on');$('conn').textContent=location.host;}
  catch(e){$('dot').classList.remove('on');$('conn').textContent='斷線，重試中…';}
}
setInterval(pollStatus,1000);

// ---- 控制 ----
['Led','Fan'].forEach(k=>{const r=$('r'+k);
  r.addEventListener('pointerdown',()=>r.dragging=1);
  r.addEventListener('input',()=>$('v'+k).textContent=r.value+'%');
  r.addEventListener('change',()=>{r.dragging=0;send(k.toLowerCase()+' '+r.value);});});
$('swAuto').onclick=()=>send('auto '+(st.auto?0:1));
$('swMist').onclick=()=>send('mist '+(st.mist?0:1));
$('bFreq').onclick=()=>send('freq '+$('nFreq').value);
$('bPump').onclick=()=>send('pump '+$('nPump').value);
$('bPumpStop').onclick=()=>send('pump 0');
$('bThresh').onclick=()=>send('thresh '+$('nThresh').value);
$('bWaterNow').onclick=()=>send('water');
$('bTestRun').onclick=()=>send(st.test?'status':'test '+$('nTest').value);
$('bSweep').onclick=()=>{if(confirm('掃描約 25 秒，期間網頁不會更新，確定？'))send('sweep');};
$('bOff').onclick=()=>send('off');
$('bStatus').onclick=()=>send('status');
$('bClear').onclick=()=>$('log').textContent='';
$('f').onsubmit=e=>{e.preventDefault();send($('c').value);$('c').value='';};

// ---- WiFi ----
const wDesc={unset:'尚未設定',saving:'已儲存，準備連線…',connecting:'連線中…',connected:'已連上',failed:'連不上'};
let wWatch=0,wTarget='',wFilled=0;  // wWatch：送出後追蹤結果的截止時間
const wMsg=t=>$('wMsg').textContent=t;
const bytes=s=>new TextEncoder().encode(s).length;
function wRender(w){
  let t=w.ssid?`${w.ssid}：${wDesc[w.state]||w.state}`:'尚未設定 WiFi';
  if(w.state==='connected')t+=`・IP ${w.ip}・${w.rssi} dBm`;
  if(w.state==='failed')t+=w.st===1?'（找不到這個名稱）':'（請確認密碼）';
  if(w.ap)t+=`\n熱點 ${w.apSsid} 開啟中（${w.apIp}）`;
  $('wSt').textContent=t;
  if(!wFilled&&w.ssid&&!$('wSsid').value){$('wSsid').value=w.ssid;wFilled=1;}
  if(!wWatch)return;
  if(w.state==='connected'){wWatch=0;
    wMsg(`已連上 ${w.ssid}！${w.ap?'熱點 60 秒後關閉，':''}手機切回 ${w.ssid} 後開 http://plant.local/ 或 http://${w.ip}/`);}
  else if(w.state==='failed'){wWatch=0;wMsg('連不上，請檢查名稱和密碼後重試');}
}
async function pollWifi(){
  try{wRender(await (await fetch('/wifi')).json());}
  catch(e){if(wWatch)wMsg(`和主板斷線（熱點可能換頻道，手機會自動重連）。若一直連不回來：成功的話手機切到 ${wTarget} 開 http://plant.local/；失敗的話熱點會再開。`);}
  if(wWatch&&Date.now()>wWatch){wWatch=0;wMsg('等太久沒有結果，請看 LOG 或重新整理');}
  setTimeout(pollWifi,wWatch?1000:5000);
}
$('wShow').onchange=()=>$('wPass').type=$('wShow').checked?'text':'password';
$('wf').onsubmit=async e=>{e.preventDefault();
  const s=$('wSsid').value,p=$('wPass').value;
  if(!s||bytes(s)>32)return wMsg('WiFi 名稱要 1–32 bytes');
  if(p&&(p.length<8||p.length>63))return wMsg('密碼要 8–63 字元，開放網路請留空');
  $('wSave').disabled=true;
  try{const r=await fetch('/wifi',{method:'POST',body:new URLSearchParams({ssid:s,pass:p})});
    if(!r.ok){wMsg(await r.text());return;}
    $('wPass').value='';wTarget=s;wWatch=Date.now()+45000;
    wMsg('已儲存，連線中…');wRender(await r.json());
  }catch(e){wMsg('送出失敗：'+e.message);}
  finally{$('wSave').disabled=false;}
};
$('wScan').onclick=async()=>{const b=$('wScan'),L=$('wList');b.disabled=true;b.textContent='掃描中…';
  try{for(let i=0;i<30;i++){const r=await fetch('/scan');
      if(r.status===200){const list=await r.json();L.replaceChildren();
        if(!list.length)wMsg('找不到 WiFi');
        list.forEach(n=>{const x=document.createElement('button');x.type='button';
          x.textContent=`${n.s}${n.l?' 🔒':''} ${n.r}`;
          x.onclick=()=>{$('wSsid').value=n.s;$('wPass').focus();};L.appendChild(x);});
        return;}
      await new Promise(z=>setTimeout(z,500));}
    wMsg('掃描逾時，請再試一次');
  }catch(e){wMsg('掃描失敗：'+e.message);}
  finally{b.disabled=false;b.textContent='掃描';}
};
pollStatus();pollLog();pollWifi();
</script></body></html>)HTML";
