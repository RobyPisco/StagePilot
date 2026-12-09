package it.stagepilot.app.data

import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

@Serializable data class LiveCue(val session: String, val sequence: Long = 0, val index: Int = 0, val playing: Boolean = false, val skipLead: Boolean = false, val anchor: String = "", val action: Long = 0, val positionMs: Long = 0L)
@Serializable data class LiveLibrary(val session: String, val db: DB, val protocol:Int = 1)

/** Immutable set snapshot: live commands never write to either library. */
class LiveRoom(val library: LiveLibrary, val code: String = (100000 + SecureRandom().nextInt(900000)).toString(), private val now: () -> Long = System::currentTimeMillis) {
    private var cue = LiveCue(library.session)
    private val peers = mutableMapOf<String,Long>()
    @Synchronized fun current() = cue
    @Synchronized fun publish(index:Int,playing:Boolean,skipLead:Boolean=false,anchor:String="",action:Long=0,positionMs:Long=0L) {
        require(index in library.db.band.curSet!!.items.indices)
        val next=LiveCue(library.session,cue.sequence,index,playing,skipLead,anchor,action,positionMs.coerceAtLeast(0L))
        if(next!=cue) cue=next.copy(sequence=cue.sequence+1)
    }
    fun authorized(value:String?):Boolean = value != null && value.length==6 && MessageDigest.isEqual(code.toByteArray(),value.toByteArray())
    @Synchronized fun touch(id:String) { if(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) {peers[id]=now(); peers.entries.removeAll{now()-it.value>15000}} }
    @Synchronized fun peerCount():Int = peers.values.count{now()-it<5000}
    companion object {
        fun snapshot(band:Band,set:SetList):LiveLibrary {
            require(set.items.isNotEmpty()) {"La scaletta è vuota."}
            val ids=set.items.mapNotNull{it.id}.toSet()
            val songs=band.songs.filter{it.id in ids}.map{it.copy(tr=0,scroll=1.0,notes=it.notes.toMap(),tags=it.tags.toList())}
            require(set.items.all{it.isMark || songs.any{s->s.id==it.id}}) {"La scaletta contiene un brano mancante."}
            val shared=Band(band.id,band.name,songs=songs,sets=listOf(set.copy(items=set.items.toList())),cur=set.id)
            return LiveLibrary(UUID.randomUUID().toString(),DB(bands=listOf(shared),curBand=band.id))
        }
    }
}

class LiveRoomServer(private val room:LiveRoom,port:Int=8766):NanoHTTPD(port) {
    override fun serve(session:IHTTPSession):Response {
        fun reply(status:Response.Status,text:String,mime:String="application/json; charset=utf-8")=newFixedLengthResponse(status,mime,text).apply {
            addHeader("Cache-Control","no-store");addHeader("X-Content-Type-Options","nosniff")
        }
        if(session.method!=Method.GET)return reply(Response.Status.METHOD_NOT_ALLOWED,"{\"error\":\"Sola lettura\"}")
        if(session.uri=="/" || session.uri=="/index.html") {
            return reply(Response.Status.OK, BAND_LIVE_WEB_FOLLOWER_HTML, "text/html; charset=utf-8")
        }
        val origin = session.headers["origin"]
        val host = session.headers["host"]
        if(origin!=null && (host==null || origin!="http://$host")) return reply(Response.Status.FORBIDDEN,"{\"error\":\"Usa StagePilot\"}")
        if(!room.authorized(session.headers["x-live-code"]))return reply(Response.Status.FORBIDDEN,"{\"error\":\"Codice non valido\"}")
        return when(session.uri) {
            "/live/library"->reply(Response.Status.OK,AppJson.encodeToString(LiveLibrary.serializer(),room.library))
            "/live/state"->{
                if(session.headers["x-live-session"]!=room.library.session)return reply(Response.Status.CONFLICT,"{\"error\":\"Sessione terminata\"}")
                room.touch(session.headers["x-live-device"].orEmpty())
                reply(Response.Status.OK,AppJson.encodeToString(LiveCue.serializer(),room.current()))
            }
            else->reply(Response.Status.NOT_FOUND,"{\"error\":\"Non trovato\"}")
        }
    }
}

private val BAND_LIVE_WEB_FOLLOWER_HTML = """<!doctype html>
<html lang="it"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>StagePilot · Band Live</title>
<style>
:root{--bg:#101114;--panel:#181b21;--ink:#f2f4f8;--dim:#9aa4b5;--accent:#7eb8ff;--deep:#1b2838;--line:#262b35}
*{box-sizing:border-box}html,body{margin:0;height:100%;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif}
.app{display:flex;flex-direction:column;height:100%}
header{display:flex;align-items:center;gap:10px;padding:10px 14px;background:var(--panel);border-bottom:1px solid var(--line)}
.title{font-size:20px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.sub{font-size:12px;color:var(--dim)}
.key{margin-left:auto;background:var(--accent);color:#09111b;font-weight:800;font-family:monospace;font-size:18px;padding:4px 12px;border-radius:8px}
.bar{display:flex;align-items:center;gap:8px;padding:6px 14px;background:var(--deep);color:var(--accent);font-size:12px;flex-wrap:wrap}
.bar button,footer button{background:var(--panel);color:var(--ink);border:1px solid var(--line);border-radius:8px;padding:6px 10px;font-size:13px;font-weight:600;cursor:pointer}
.bar button.on{background:var(--accent);color:#09111b;border-color:var(--accent)}
main{flex:1;overflow-y:auto;padding:16px 18px 48px}
.sec{color:var(--accent);font-weight:800;letter-spacing:1.4px;text-transform:uppercase;font-size:.72em;margin:18px 0 6px}
.line{line-height:1.5;padding:2px 6px;border-radius:6px;white-space:pre-wrap}
.line.now,.sec.now{background:rgba(126,184,255,.18)}
.seg{display:inline-flex;flex-direction:column;vertical-align:bottom}
.ch{color:var(--accent);font-family:monospace;font-weight:700;font-size:.82em;min-height:1.1em;padding-right:6px}
.pill{display:inline-block;background:var(--accent);color:#09111b;font-weight:700;font-size:12px;padding:2px 8px;border-radius:6px;margin-bottom:10px}
.note{background:var(--panel);border-radius:8px;padding:10px 12px;margin-bottom:10px;font-size:14px;color:var(--dim)}
footer{display:flex;align-items:center;gap:8px;padding:8px 14px;background:var(--panel);border-top:1px solid var(--line);flex-wrap:wrap}
.login{max-width:340px;margin:60px auto;padding:22px;background:var(--panel);border-radius:14px;border:1px solid var(--line)}
.login input{width:100%;padding:12px;border-radius:10px;border:1px solid var(--line);background:var(--bg);color:var(--ink);font-size:20px;font-family:monospace;margin:10px 0 14px;text-align:center}
.login button{width:100%;padding:12px;border-radius:10px;border:0;background:var(--accent);color:#09111b;font-weight:800;font-size:16px;cursor:pointer}
</style></head><body>
<div id="root" class="app"></div>
<script>
const root=document.getElementById('root');
const params=new URLSearchParams(location.search);
let code=params.get('code')||sessionStorage.getItem('sp-live-code')||'';
const dev='web_'+Math.random().toString(36).slice(2,10);
let lib=null,cue=null,following=true,tr=0,fs=22,lastIdx=-1,lastAction=-1,playing=false,clockSec=0,lastFrame=0,pollTimer=null;
const PC={C:0,'C#':1,Db:1,D:2,'D#':3,Eb:3,E:4,F:5,'F#':6,Gb:6,G:7,'G#':8,Ab:8,A:9,'A#':10,Bb:10,B:11};
const NM=['C','C#','D','Eb','E','F','F#','G','Ab','A','Bb','B'];
function tp(s,n){return !n||!s?s:s.replace(/[A-G][#b]?/g,m=>NM[(PC[m]+n+120)%12]);}
function secs(d){const m=/^(\d+):([0-5]\d)$/.exec((d||'').trim());return m?+m[1]*60+ +m[2]:0;}
function esc(s){return (s||'').replace(/[&<>]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]));}
function renderLogin(err){
  root.innerHTML='<div class="login"><h2 style="margin:0 0 6px">StagePilot · Band Live</h2><p class="sub">Inserisci il codice a 6 cifre mostrato sul tablet capofila.</p>'+(err?'<p style="color:#ff8a80;font-size:13px">'+esc(err)+'</p>':'')+'<input id="c" inputmode="numeric" maxlength="6" value="'+esc(code)+'" placeholder="000000"><button id="go">Entra nella band</button></div>';
  document.getElementById('go').onclick=()=>{code=document.getElementById('c').value.replace(/\D/g,'').slice(0,6);connect();};
}
async function connect(){
  if(code.length!==6){renderLogin('Inserisci un codice di 6 cifre.');return;}
  try{
    const r=await fetch('/live/library',{headers:{'X-Live-Code':code}});
    if(!r.ok)throw new Error('Codice non valido o sessione chiusa.');
    lib=await r.json();sessionStorage.setItem('sp-live-code',code);
    renderShell();poll();requestAnimationFrame(tick);
  }catch(e){renderLogin(e.message);}
}
function curSong(){
  const b=lib&&lib.db&&lib.db.bands&&lib.db.bands[0];if(!b)return null;
  const set=b.sets.find(s=>s.id===b.cur)||b.sets[0];if(!set)return null;
  const idx=cue?cue.index:0;const item=set.items[idx];if(!item)return null;
  if(item.type==='mark')return {mark:true,label:item.label||'Pausa',dur:item.dur||'',idx,total:set.items.length};
  const song=b.songs.find(s=>s.id===item.id);return song?{...song,idx,total:set.items.length}:null;
}
function renderShell(){
  root.innerHTML='<header><div style="min-width:0"><div class="title" id="t">Band Live</div><div class="sub" id="sub"></div></div><div class="key" id="k"></div></header><div class="bar"><span id="st" style="flex:1">Collegato al capofila</span><button id="fol" class="on">Segui</button></div><main id="m"></main><footer><button id="tm">Tono −</button><span id="tv" style="font-family:monospace;min-width:28px;text-align:center">0</span><button id="tp">Tono +</button><span style="flex:1"></span><button id="fm">A−</button><button id="fp">A+</button></footer>';
  document.getElementById('fol').onclick=()=>{following=!following;document.getElementById('fol').className=following?'on':'';document.getElementById('fol').textContent=following?'Segui':'Libero';};
  document.getElementById('tm').onclick=()=>{tr=Math.max(-11,tr-1);drawSong();};
  document.getElementById('tp').onclick=()=>{tr=Math.min(11,tr+1);drawSong();};
  document.getElementById('fm').onclick=()=>{fs=Math.max(14,fs-2);drawSong();};
  document.getElementById('fp').onclick=()=>{fs=Math.min(44,fs+2);drawSong();};
  drawSong();
}
function drawSong(){
  const s=curSong(),m=document.getElementById('m');if(!s||!m)return;
  document.getElementById('t').textContent=(s.idx+1)+'/'+s.total+' · '+(s.mark?s.label:s.title);
  document.getElementById('sub').textContent=s.mark?s.dur:[s.artist,s.bpm?s.bpm+' BPM':'',s.dur].filter(Boolean).join(' · ');
  document.getElementById('k').textContent=s.mark?'':tp(s.key||'',tr);
  document.getElementById('tv').textContent=(tr>0?'+':'')+tr;
  m.style.fontSize=fs+'px';
  if(s.mark){m.innerHTML='<div style="text-align:center;margin-top:25vh;font-size:42px;font-weight:800">'+esc(s.label)+'</div>';return;}
  let html='';
  if(s.capo>0)html+='<div class="pill">CAPO '+s.capo+'</div>';
  if(s.notes&&s.notes.Tutti)html+='<div class="note">'+esc(s.notes.Tutti)+'</div>';
  const lines=(s.body||'').split('\n');
  lines.forEach((raw,n)=>{
    if(!raw.trim()){html+='<div style="height:10px"></div>';return;}
    if(raw.trim().startsWith('#')){html+='<div class="sec" data-line="'+n+'" data-sec="'+esc(raw.trim().slice(1).trim())+'">'+esc(raw.trim().slice(1).trim())+'</div>';return;}
    let parts=[],last=0,ch='';
    for(const mt of raw.matchAll(/\[([^\]]+)\]/g)){const tx=raw.slice(last,mt.index);if(tx||ch)parts.push([ch,tx]);ch=mt[1];last=mt.index+mt[0].length;}
    parts.push([ch,raw.slice(last)]);
    html+='<div class="line" data-line="'+n+'">'+parts.map(([c,tx])=>'<span class="seg"><span class="ch">'+(c?esc(tp(c,tr)):'&nbsp;')+'</span><span>'+(tx?esc(tx):'&nbsp;')+'</span></span>').join('')+'</div>';
  });
  m.innerHTML=html;
}
function scrollForTime(t,s,m){
  const max=m.scrollHeight-m.clientHeight;if(max<=0)return 0;
  const cues=s&&s.cues||[];
  if(!cues.length){const d=secs(s.dur)||180;return Math.min(max,Math.max(0,(t/d)*max));}
  const box=m.getBoundingClientRect(),rz=m.clientHeight*0.25,pts=[];
  const sorted=cues.slice().sort((a,b)=>a.sec-b.sec);
  for(const c of sorted){const nd=m.querySelector('[data-line="'+c.line+'"]');if(!nd)continue;const y=Math.max(0,Math.min(max,nd.getBoundingClientRect().top-box.top+m.scrollTop-rz));pts.push({sec:c.sec,y});}
  if(!pts.length)return 0;
  if(pts[0].sec>0)pts.unshift({sec:0,y:0});
  const end=Math.max(secs(s.dur)||0,pts[pts.length-1].sec+12);
  if(pts[pts.length-1].y<max)pts.push({sec:end,y:max});
  if(t<=pts[0].sec)return pts[0].y;if(t>=pts[pts.length-1].sec)return pts[pts.length-1].y;
  for(let i=0;i<pts.length-1;i++){const a=pts[i],b=pts[i+1];if(t<=b.sec)return a.y+(b.y-a.y)*((t-a.sec)/Math.max(.001,b.sec-a.sec));}
  return max;
}
function tick(now){
  const dt=lastFrame?(now-lastFrame)/1000:0;lastFrame=now;
  const m=document.getElementById('m'),s=curSong();
  if(following&&playing&&m&&s&&!s.mark){
    clockSec+=dt;m.scrollTop=scrollForTime(clockSec,s,m);
    const cues=s.cues||[];let curLine=-1;
    for(const c of cues)if(c.sec<=clockSec)curLine=c.line;
    m.querySelectorAll('.now').forEach(el=>el.classList.remove('now'));
    if(curLine>=0){const nd=m.querySelector('[data-line="'+curLine+'"]');if(nd)nd.classList.add('now');}
  }
  requestAnimationFrame(tick);
}
async function poll(){
  try{
    const r=await fetch('/live/state',{headers:{'X-Live-Code':code,'X-Live-Session':lib.session,'X-Live-Device':dev}});
    if(r.status===409){document.getElementById('st').textContent='Sessione terminata dal capofila';return;}
    if(r.ok){
      cue=await r.json();
      document.getElementById('st').textContent=(following?'Segui il capofila':'Lettura libera')+(cue.playing?' · IN RIPRODUZIONE':'');
      if(following){
        if(cue.index!==lastIdx){lastIdx=cue.index;clockSec=0;drawSong();const m=document.getElementById('m');if(m)m.scrollTop=0;}
        playing=!!cue.playing;
        if(cue.positionMs>0&&Math.abs(clockSec-cue.positionMs/1000)>0.6){clockSec=cue.positionMs/1000;const m=document.getElementById('m'),s=curSong();if(m&&s&&!s.mark)m.scrollTop=scrollForTime(clockSec,s,m);}
        if(cue.action!==lastAction){lastAction=cue.action;const m=document.getElementById('m');if(m&&cue.anchor){if(cue.anchor==='@top'){clockSec=0;m.scrollTop=0;}else{const nd=m.querySelector('[data-sec="'+CSS.escape(cue.anchor)+'"]');if(nd)nd.scrollIntoView({behavior:'smooth',block:'start'});}}}
      }
    }
  }catch(_){const st=document.getElementById('st');if(st)st.textContent='Riconnessione in corso…';}
  pollTimer=setTimeout(poll,150);
}
if(code.length===6)connect();else renderLogin('');
</script></body></html>"""
