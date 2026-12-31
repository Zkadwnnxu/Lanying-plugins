package com.github.tvbox.osc.mobile.ext.music


internal const val LYRIC_READER = """
function lyricText(value,depth=0){
  if(typeof value==="string") return value.trim() ? value.slice(0,120000) : "";
  if(!value || depth>=4) return "";
  for(const key of ["rawLrc","lrc","lyric","lyrics","lrcContent","lyricText","data"]){
    const text=lyricText(value[key],depth+1);
    if(text) return text;
  }
  return "";
}
"""

private const val PROVIDER_SCRIPT = """
$LYRIC_READER
async function invoke(job) {
 const calls=new Map(), cache=new Map(), inflated=new Map();
 let seq=0;
 self.onmessage=e=>{
    const callback=calls.get(e.data.id);
    if(callback){calls.delete(e.data.id); callback(e.data.reply)}
 };
 const request=async o=>{
    // Decline unsupported encrypted QRC before dispatch so the plugin can select its LRC fallback.
    if(job.action==="lyrics" && typeof o.body==="string" && o.body.includes("GetPlayLyricInfo")){
      let req;
      try { req=JSON.parse(o.body)?.req } catch (_) { /* Not a JSON request. */ }
      if(req?.module==="music.musichallSong.PlayLyricInfo" && req.method==="GetPlayLyricInfo"
          && req.param?.crypt===1 && req.param?.qrc===1) throw Error("unsupported");
    }
    const id=++seq;
    const reply=await new Promise(done=>{
        calls.set(id,done);
        postMessage({id,url:o.url,options:{method:o.method||"GET",headers:o.headers||{},body:o.body},binary:o.responseType==="bytes"});
    });
    if(!reply) throw Error("network");
    let body=reply.body;
    if(reply.plain) inflated.set(body.slice(reply.skip*2),reply.plain);
    if(o.responseType==="json" && typeof body==="string")try{body=JSON.parse(body)}catch(_){}
    return {status:reply.statusCode,body,headers:reply.headers};
 };
 const C=self.CryptoJS;
 if(!C?.enc?.Hex || typeof C.MD5!=="function" || !C.AES) throw Error("runtime");
 const words=s=>C.enc.Hex.parse(s);
 const hex=b=>Array.from(b,x=>x.toString(16).padStart(2,"0")).join("");
 const enc=k=>({utf8:C.enc.Utf8,base64:C.enc.Base64,hex:C.enc.Hex,latin1:C.enc.Latin1})[(k||"utf8").toLowerCase().replace("-","")];
 const sdk={
   http:{request},settings:{},storage:{get:k=>cache.get(k),set:(k,v)=>cache.set(k,v),remove:k=>cache.delete(k)},
   log:{debug(){},info(){},warn(){},error(){}},
   text:{decodeHtml:s=>String(s).replace(/&amp;/g,"&").replace(/&quot;/g,'"').replace(/&#39;/g,"'").replace(/&lt;/g,"<").replace(/&gt;/g,">")},
   bytes:{
     decompress:(v,format)=>{
       if(format!=="zlib"||!inflated.has(v)) throw Error("unsupported");
       return inflated.get(v);
     },
     encode:(v,k)=>enc(k).parse(String(v)).toString(),decode:(v,k)=>words(v).toString(enc(k))},
   crypto:{
     randomBytes:n=>hex(crypto.getRandomValues(new Uint8Array(n))),
     hash:(alg,v)=>C[alg.toUpperCase().replace("-","")](words(v)).toString(),
     hmacSha256:(key,v)=>C.HmacSHA256(words(v),words(key)).toString(),
     aesEncrypt:o=>C.AES.encrypt(words(o.dataHex),words(o.keyHex),{
       iv:words(o.ivHex||""),mode:C.mode[o.mode.toUpperCase()],padding:C.pad.Pkcs7
     }).ciphertext.toString()
   }
 };
 const query=p=>Object.keys(p||{}).map(k=>encodeURIComponent(k)+"="+encodeURIComponent(p[k])).join("&");
 const axios=async (url,opt={})=>{
   const o=typeof url==="string"?{...opt,url}:url;
   const q=query(o.params);
   const r=await request({...o,url:o.url+(q?(o.url.includes("?")?"&":"?")+q:""),
     body:typeof o.data==="object"?JSON.stringify(o.data):o.data,responseType:o.responseType||"json"});
   if(r.status>=400)throw Error("http");
   return {...r,data:r.body};
 };
 axios.get=axios;axios.request=axios;axios.default=axios;
 axios.post=(url,data,opts)=>axios(url,{...opts,data,method:"POST"});
 const deps={"axios":axios,"crypto-js":C,"qs":{stringify:query}};
 const module={exports:{}};
 const require=k=>{if(Object.hasOwnProperty.call(deps,k)&&deps[k])return deps[k];throw Error("dependency")};
 const globals={Math,JSON,Number,String,Object,Promise,Symbol,Array,Function,Reflect,Date,Boolean,Set,Map,RegExp,Error,TypeError,RangeError,ArrayBuffer,Uint8Array,Int32Array,Uint32Array,BigInt,TextEncoder,TextDecoder,parseInt,parseFloat,isNaN,isFinite,encodeURIComponent,decodeURIComponent,encodeURI,decodeURI,setTimeout,clearTimeout,console,atob:self.atob.bind(self),btoa:self.btoa.bind(self),performance:{now:()=>self.performance.now()}};
 new Function("module","exports","require","globalThis",job.text)(module,module.exports,require,globals);
 const plugin=module.exports.default||module.exports;
 const h=plugin.handlers, m=plugin.manifest||plugin;
 const isProvider=!!h;
 const entity=job.entity||{}, tag=job.tag||{};
 const params={kind:job.action==="searchLists"?"sheet":"music",query:job.query||"",entity,tag,limit:40,cursor:null};
 const d=h?.discovery;
 const caps={search:!!(h?.search||plugin.search),charts:!!(d?.charts||plugin.getTopLists),
   lists:!!(d?.playlists||plugin.getRecommendSheetsByTag),lyrics:!!(h?.lyrics?.get||plugin.getLyric),
   play:!!(h?.media?.prepare||h?.media?.resolve||plugin.getMediaSource)};
 const array=v=>Array.isArray(v)?v:(v?.items||v?.data||v?.musicList||v?.songs||[]);
 const flat=v=>array(v).flatMap(x=>Array.isArray(x?.data)?x.data:[x]).filter(Boolean);
 const charts=async()=>flat(h?await d.charts(params,sdk):await plugin.getTopLists());
 const lists=async()=>flat(h?await d.playlists(params,sdk):await plugin.getRecommendSheetsByTag(tag,1));
 const songs=async (entry,chart)=>array(h?await h.collections.members({...params,entity:{...entry,type:chart?"chart":"sheet",kind:chart?"chart":"sheet"}},sdk):
   chart?await plugin.getTopListDetail(entry,1):await plugin.getMusicSheetInfo(entry,1));
 switch(job.action){
  case "inspect":
    if(!caps.search&&!caps.charts&&!caps.lists)throw Error("unsupported");
    return {caps,name:m.name||m.platform,version:m.version,source:m.sourceId};
  case "search":case "searchLists":
    return {rows:array(h?await h.search(params,sdk):await plugin.search(params.query,1,params.kind))};
  case "charts":return {rows:await charts()};
  case "lists":return {rows:await lists()};
  case "songs":return {rows:await songs(entity,job.chart)};
  case "recommended":{
    if(caps.charts){
      try{
        const all=await charts();
        if(all.length){const rows=await songs(all[0],true);if(rows.length)return {rows}}
      }catch(e){if(!caps.lists)throw e}
    }
    if(caps.lists){
      const all=await lists();
      if(all.length)return {rows:await songs(all[0],false)};
    }
    throw Error("unsupported");
  }
  case "video":{
    if(!h?.media?.video&&!plugin.getMvSource&&!plugin.getMVSource)return {unsupported:true};
    const v=h?.media?.video?await h.media.video({entity,quality:"720p"},sdk):
      await (plugin.getMvSource||plugin.getMVSource).call(plugin,entity,"720p");
    return {url:[v,v?.url,v?.data?.url].find(x=>typeof x==="string")||""};
  }
  case "comments":{
    if(!h?.comments?.list&&!plugin.getMusicComments)return {unsupported:true};
    const result=h?.comments?.list?await h.comments.list({...params,cursor:job.cursor||null,limit:20},sdk):
      await plugin.getMusicComments(entity,Number(job.cursor)||1);
    const rows=array(result).slice(0,20).map(x=>({
      author:String(x.nickName||x.nickname||x.user?.nickname||"听友").slice(0,60),
      text:String(x.comment||x.content||x.text||"").slice(0,1500)
    })).filter(x=>x.text);
    return {rows,cursor:result?.nextCursor||(!h&&result?.isEnd===false?String((Number(job.cursor)||1)+1):"")};
  }
  case "lyrics":{
    if(!caps.lyrics)return {lyric:""};
    const l=h?.lyrics?.get?await h.lyrics.get({entity},sdk):await plugin.getLyric(entity);
    return {lyric:lyricText(l)};
  }
  case "play":{
    const qualities=Object.keys(entity.qualities||{});
    const options=Array.isArray(m.supportedQualities)&&m.supportedQualities.length?m.supportedQualities:qualities;
    const wanted=job.quality==="flac24bit"&&options.includes("hires")?"hires":job.quality;
    const quality=options.includes(wanted)?wanted:
      ["hires","flac24bit","flac","320k","128k"].find(q=>options.includes(q))||options[0]||"standard";
    const platforms=job.lxPlatforms||[];
    const direct=h?.media?.resolve && !job.bound && (["master","atmos"].includes(quality) || (job.direct && !platforms.length));
    if(h?.media?.prepare && !direct){
      const prepared=await h.media.prepare({entity,quality},sdk);
      if(prepared?.protocol==="lx" && (job.bound || !h.media.resolve || platforms.includes(prepared.source)))
        return {prepared,options,direct:!!h.media.resolve};
    }
    const media=h?await h.media.resolve({entity,quality},sdk):await plugin.getMediaSource(entity,quality);
    const url=[media,media?.url,media?.data?.url].find(v=>typeof v==="string" && v.trim());
    return {url:url?.trim()||"",options,requested:quality==="hires"?"flac24bit":quality,reported:media?.quality??media?.data?.quality};
  }
  default:throw Error("unsupported");
 }
}
invoke(INPUT).then(value=>postMessage({result:value})).catch(e=>{
 const known=["runtime","unsupported","dependency","network","http"];
 const kinds=["TypeError","ReferenceError","SyntaxError","RangeError"];
 postMessage({failed:known.includes(e?.message)?e.message:kinds.includes(e?.name)?e.name:"plugin"});
});
"""

internal val PROVIDER_BOOT = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; connect-src 'none'; worker-src blob:; script-src 'unsafe-inline' 'unsafe-eval' blob:">
<script>
let worker,result=null;
const pending=[];
function poll(){return result===null?pending.shift()||null:result}
function inspect(text,libs,job){
 const template=""" + org.json.JSONObject.quote(PROVIDER_SCRIPT) + """;
 job.text=text;
 const url=URL.createObjectURL(new Blob([libs.crypto,"\nconst INPUT=",JSON.stringify(job),";\n",template],{type:"text/javascript"}));
 worker=new Worker(url);
 const end=r=>{worker.terminate();URL.revokeObjectURL(url);result=r};
 worker.onerror=()=>end({failed:"worker"});
 worker.onmessage=e=>{
   const m=e.data||{};
   try{
     if(m.result||m.failed){
       if(m.result?.rows) m.result.rows=m.result.rows.slice(0,100);
       return end(JSON.stringify(m).length<=400000?m:{failed:"size"});
     }
     if(Number.isInteger(m.id)&&typeof m.url==="string"&&pending.length<8&&JSON.stringify(m).length<=65536)pending.push(m);
     else end({failed:"protocol"});
   } catch(_){end({failed:"protocol"})}
 };
}
</script>"""
