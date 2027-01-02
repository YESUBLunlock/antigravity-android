#!/usr/bin/env python3
"""
web/patch_main.py - Dynamic patcher for web/main.js (Antigravity v2.43.4 / upstream 2.43.1 Android UI).

Applies:
1. Android Bridge theme sync hooks (window.Android.getTheme / setTheme / setThemeByUser).
2. Original PC AuxPane v2 redesign, mobile Overview button (Iqe), and built-in iframe Preview tab (aFc).
3. Original PC Customizations (Smart Marketplace V3 + Custom Marketplaces | Installed + +Add menu & updates),
   Automations (vLe), and Android Application anchor inside Settings -> General.
4. Voice Mode, Microphone, Permissions Selector badge, Orchestrator Model Selection, /sdcard default path, and touch/menu fixes.
5. Global Root ErrorBoundary (__AgRootEB) above SettingsModal & Router.
6. Android host sandbox capability check (uOa()) so Android WebView never masquerades as desktop Linux with user namespaces.
7. Lexical composer Arabic/RTL BiDi isolation (agy-lexical-composer).
8. Gemini API Key (BYOK) in Settings -> Models + native Android relaunchApp().
9. Official plugin OAuth flow (preferredSignInMode=1 local loopback redirect, window.Android.openUrl) and PDF.js error unmask.
10. Background WebView notification visibility gate (document.visibilityState === "hidden" || !document.hasFocus()).
11. Settings modal Skia OpenGL masked-surface fix & on-demand lazy mounting of inactive Settings screens (_agVis).
12. ConversationView Skia OpenGL maskImage bypass, visualViewport height guard, dvh/cqh/:has() fallbacks for Android 10/11,
    and BaseUI Select popup non-modal / fixed / unmasked / no-slideIn fixes (oV/qV).
13. Official 30+1 language upstream i18n (enable-i18n in Settings -> Appearance + Arabic ar + Android sync),
    sidebar preservation across N5d locale remounts (defaultCollapsed + tHe), and Seasonal Touches (holidayFrost) unlock.
14. Official Remote Control in Settings -> Environments (Credentials) + #agy-remote-host-mode-anchor for zero-WebView Host Mode.
15. Terminal Extra-Keys mount point ([data-agy-term-extrakeys]), sticky CTRL/ALT input transformer in xterm.js (LCe),
    and Android /sdcard symlink terminal listKey matching (Cob/Yob/Vob).
"""

import os
import sys


def must_replace(content, old, new, label, expected_count=1):
    cnt = content.count(old)
    if cnt != expected_count:
        raise RuntimeError(f"[web-patch-2.43.4] expected count={expected_count} for {label}, got {cnt}")
    print(f"  [OK] {label}" + (f" (x{cnt})" if cnt > 1 else ""))
    return content.replace(old, new, expected_count)


OLD_MP_BLOCK_V3 = 'searchMarketplace:async z=>{typeof window!=="undefined"&&!window.__agMpSmartV3&&(window.__agMpSmartV3=!0,window.__agLoadMarketplaceCatalog=()=>{if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;window.__agMpCatalogPromise=(async()=>{var base={featured:[],search:{customizations:[],groups:[]},details:{}};try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);tid&&clearTimeout(tid);if(r2.ok){var rem=await r2.json();if(rem&&typeof rem==="object"){var rc=(rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],rIds=new Set(rc.map(x=>x.id)),mc=rc.map(x=>Object.assign({_androidNative:!0},x)).concat(bc.filter(x=>!rIds.has(x.id))),rg2=(rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg2.map(x=>x.id)),mg=rg2.concat(bg.filter(x=>!rgIds.has(x.id))),bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");base={schema:1,featured:bf,search:{customizations:mc,groups:mg},details:Object.assign({},base.details||{},rem.details||{})}}}}catch(_e2){}window.__agMpCatalog=base;return base})();return window.__agMpCatalogPromise});var _SMR=yia.file.messages.find(m=>m.name==="SearchMarketplaceResponse"),_q=(z.query??"").trim().toLowerCase(),_gid=z.groupId??"",_pt=z.pageToken??"",_mpName=z.marketplace??"";if(_mpName&&_mpName!=="default"){try{return await n(B=>B.searchMarketplace(Bc(yia,{query:z.query??"",groupId:_gid,pageToken:_pt,marketplace:_mpName})))}catch(_ce){return Pf(_SMR,{customizations:[],groups:[]},{ignoreUnknownFields:!0})}}var [_cat,_sr]=await Promise.all([window.__agLoadMarketplaceCatalog().catch(()=>null),_gid==="built-for-android"?Promise.resolve(null):n(B=>B.searchMarketplace(Bc(yia,{query:z.query??"",groupId:_gid,pageToken:_pt,marketplace:_mpName}))).catch(()=>null)]);try{var _allCat=(_cat&&_cat.search&&_cat.search.customizations)||[],_allGrps=(_cat&&_cat.search&&_cat.search.groups)||[],_hasLive=!!(_sr&&_sr.customizations&&_sr.customizations.length>0);if(_pt&&_hasLive){var _natRaw=_allCat.filter(x=>x._androidNative);if(_natRaw.length>0){var _natMsg=Pf(_SMR,{customizations:_natRaw,groups:[]},{ignoreUnknownFields:!0}),_nm=new Map((_natMsg.customizations||[]).map(x=>[x.id,x]));_sr.customizations=_sr.customizations.map(x=>_nm.get(x.id)||x)}return _sr}var _srcItems=_hasLive?_allCat.filter(x=>x._androidNative):_allCat,_srcGrps=_hasLive?_allGrps.filter(x=>x.id==="built-for-android"||x._androidNative):_allGrps;if(_gid){var _g=_allGrps.find(x=>x.id===_gid);_srcItems=_g?_srcItems.filter(x=>_g.memberIds&&_g.memberIds.includes(x.id)):[]}if(_q){_srcItems=_srcItems.filter(x=>(x.displayName||"").toLowerCase().includes(_q)||(x.id||"").toLowerCase().includes(_q)||(x.description||"").toLowerCase().includes(_q))}var _localMsg=Pf(_SMR,{customizations:_srcItems,groups:_q||_gid?[]:_srcGrps},{ignoreUnknownFields:!0});if(_hasLive){var _fullNatMsg=Pf(_SMR,{customizations:_allCat.filter(x=>x._androidNative),groups:[]},{ignoreUnknownFields:!0}),_natById=new Map((_fullNatMsg.customizations||[]).map(x=>[x.id,x])),_seen=new Set((_localMsg.customizations||[]).map(x=>x.id)),_merged=(_localMsg.customizations||[]).slice();for(var _it of _sr.customizations){var _rep=_natById.get(_it.id)||_it;if(!_seen.has(_rep.id)){_seen.add(_rep.id);_merged.push(_rep)}}var _gSeen=new Set((_localMsg.groups||[]).map(x=>x.id)),_mGrps=_q||_gid?[]:(_localMsg.groups||[]).slice();if(!_q&&!_gid&&_sr.groups){for(var _gp of _sr.groups){if(!_gSeen.has(_gp.id)){_gSeen.add(_gp.id);_mGrps.push(_gp)}}}_localMsg.customizations=_merged;_localMsg.groups=_mGrps;_localMsg.nextPageToken=_sr.nextPageToken||""}return _localMsg}catch(_e2){return _sr||Pf(_SMR,{customizations:[],groups:[]},{ignoreUnknownFields:!0})}},listCustomMarketplaces:async()=>n(z=>z.listCustomMarketplaces(Bc(Aia,{}))),addCustomMarketplace:async z=>n(B=>B.addCustomMarketplace(Bc(Bia,{source:z.source,gitRef:z.gitRef??"",sparsePaths:z.sparsePaths??[],autoSync:z.autoSync??!1,validateOnly:z.validateOnly??!1}))),syncCustomMarketplace:async z=>n(B=>B.syncCustomMarketplace(Bc(Cia,{name:z.name}))),removeCustomMarketplace:async z=>n(B=>B.removeCustomMarketplace(Bc(Dia,{name:z.name}))),getMarketplaceCustomization:async z=>{typeof window!=="undefined"&&!window.__agMpSmartV3&&(window.__agMpSmartV3=!0,window.__agLoadMarketplaceCatalog=()=>{if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;window.__agMpCatalogPromise=(async()=>{var base={featured:[],search:{customizations:[],groups:[]},details:{}};try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);tid&&clearTimeout(tid);if(r2.ok){var rem=await r2.json();if(rem&&typeof rem==="object"){var rc=(rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],rIds=new Set(rc.map(x=>x.id)),mc=rc.map(x=>Object.assign({_androidNative:!0},x)).concat(bc.filter(x=>!rIds.has(x.id))),rg2=(rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg2.map(x=>x.id)),mg=rg2.concat(bg.filter(x=>!rgIds.has(x.id))),bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");base={schema:1,featured:bf,search:{customizations:mc,groups:mg},details:Object.assign({},base.details||{},rem.details||{})}}}}catch(_e2){}window.__agMpCatalog=base;return base})();return window.__agMpCatalogPromise});var _GCR=Jia.file.messages.find(m=>m.name==="GetMarketplaceCustomizationResponse"),_cat=await window.__agLoadMarketplaceCatalog().catch(()=>null),_localItem=((_cat&&_cat.search&&_cat.search.customizations)||[]).find(x=>x.id===z.id),_localDet=(_cat&&_cat.details&&_cat.details[z.id])||(_localItem?{customization:_localItem}:null);if((_localItem&&_localItem._androidNative)||(_localDet&&_localDet.customization&&_localDet.customization._androidNative)){return Pf(_GCR,_localDet,{ignoreUnknownFields:!0})}try{var _gr=await n(B=>B.getMarketplaceCustomization(Bc(Jia,{id:z.id,includePreview:z.includePreview??!1})));if(_gr&&_gr.customization)return _gr}catch(_e){}return Pf(_GCR,_localDet||{},{ignoreUnknownFields:!0})},getMarketplaceBundles:async z=>{var _GBR=xia.file.messages.find(m=>m.name==="GetMarketplaceBundlesResponse");try{return await n(B=>B.getMarketplaceBundles(Bc(xia,{ids:z.ids??[]})))}catch(_e){return Pf(_GBR,{bundles:[],customizations:[]},{ignoreUnknownFields:!0})}},getMarketplaceFeatured:async()=>{typeof window!=="undefined"&&!window.__agMpSmartV3&&(window.__agMpSmartV3=!0,window.__agLoadMarketplaceCatalog=()=>{if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;window.__agMpCatalogPromise=(async()=>{var base={featured:[],search:{customizations:[],groups:[]},details:{}};try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);tid&&clearTimeout(tid);if(r2.ok){var rem=await r2.json();if(rem&&typeof rem==="object"){var rc=(rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],rIds=new Set(rc.map(x=>x.id)),mc=rc.map(x=>Object.assign({_androidNative:!0},x)).concat(bc.filter(x=>!rIds.has(x.id))),rg2=(rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg2.map(x=>x.id)),mg=rg2.concat(bg.filter(x=>!rgIds.has(x.id))),bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");base={schema:1,featured:bf,search:{customizations:mc,groups:mg},details:Object.assign({},base.details||{},rem.details||{})}}}}catch(_e2){}window.__agMpCatalog=base;return base})();return window.__agMpCatalogPromise});var _GFR=zia.file.messages.find(m=>m.name==="GetMarketplaceFeaturedResponse");try{var _fr=await n(z=>z.getMarketplaceFeatured(Bc(zia,{})));if(_fr&&_fr.featured&&_fr.featured.length>0)return _fr}catch(_e){}try{var _cat=await window.__agLoadMarketplaceCatalog();return Pf(_GFR,{featured:((_cat&&_cat.featured)||[]).filter(x=>x.id!=="android-featured-hero"),customizations:(_cat&&_cat.search&&_cat.search.customizations)||[]},{ignoreUnknownFields:!0})}catch(_e2){return Pf(_GFR,{featured:[],customizations:[]},{ignoreUnknownFields:!0})}},getOnboardingPersonas:async()=>n(z=>z.getOnboardingPersonas(Bc(Eia,{}))),detectExternalAgentMigrations:async()=>n(z=>z.detectExternalAgentMigrations(Bc(Fia,{}))),importExternalAgentMigrations:async z=>n(B=>B.importExternalAgentMigrations(Bc(Gia,{selectedItemIds:z.selectedItemIds,selectedSessionIds:z.selectedSessionIds}))),getMarketplacePluginUpdates:async z=>n(B=>B.getMarketplacePluginUpdates(Bc(Hia,{}),z?.signal?{signal:z.signal}:void 0)),dismissMarketplacePluginUpdates:async z=>n(B=>B.dismissMarketplacePluginUpdates(Bc(Iia,{ids:z?.ids??[]}))),installCustomization:async z=>{typeof window!=="undefined"&&!window.__agMpSmartV3&&(window.__agMpSmartV3=!0,window.__agLoadMarketplaceCatalog=()=>{if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;window.__agMpCatalogPromise=(async()=>{var base={featured:[],search:{customizations:[],groups:[]},details:{}};try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);tid&&clearTimeout(tid);if(r2.ok){var rem=await r2.json();if(rem&&typeof rem==="object"){var rc=(rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],rIds=new Set(rc.map(x=>x.id)),mc=rc.map(x=>Object.assign({_androidNative:!0},x)).concat(bc.filter(x=>!rIds.has(x.id))),rg2=(rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg2.map(x=>x.id)),mg=rg2.concat(bg.filter(x=>!rgIds.has(x.id))),bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");base={schema:1,featured:bf,search:{customizations:mc,groups:mg},details:Object.assign({},base.details||{},rem.details||{})}}}}catch(_e2){}window.__agMpCatalog=base;return base})();return window.__agMpCatalogPromise});var _ICR=Kia.file.messages.find(m=>m.name==="InstallCustomizationResponse"),_cat=await window.__agLoadMarketplaceCatalog().catch(()=>null),_c=((_cat&&_cat.search&&_cat.search.customizations)||[]).find(x=>x.id===z.id),_pname=(z.id||"").split("/").pop(),_url=(_c&&_c.source&&_c.source.archive&&_c.source.archive.url)||"",_mp=(_c&&_c.marketplace)||"antigravity-plugins-official",_ver=(_c&&_c.version)||"1.0.0",_isNat=!!(_c&&_c._androidNative)||["agy-video-studio","agy-office-studio","agy-device-hub","craft-anything","chrome-devtools-plugin","android-cli-plugin","science"].includes(_pname);if(_isNat&&window.Android&&window.Android.installMarketplacePlugin){try{var _njr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,z.id,_mp,_ver));await new Promise(r=>setTimeout(r,350));return Pf(_ICR,_njr,{ignoreUnknownFields:!0})}catch(_ne){}}try{var _ir=await n(B=>B.installCustomization(Bc(Kia,{id:z.id,bundleId:z.bundleId,isUpgrade:z.isUpgrade,excludedMemberIds:z.excludedMemberIds??[]})));if(_ir&&_ir.success){try{window.Android&&window.Android.postProcessInstalledPlugin&&window.Android.postProcessInstalledPlugin(_pname)}catch(_pe){}return _ir}}catch(_e){}try{if(window.Android&&window.Android.installMarketplacePlugin){var _jr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,z.id,_mp,_ver));await new Promise(r=>setTimeout(r,350));return Pf(_ICR,_jr,{ignoreUnknownFields:!0})}}catch(_e2){return Pf(_ICR,{success:!1,message:String(_e2)},{ignoreUnknownFields:!0})}return Pf(_ICR,{success:!1,message:"Marketplace install unavailable"},{ignoreUnknownFields:!0})},'

_MP_V4_INIT = (
    'typeof window!=="undefined"&&!window.__agMpSmartV4&&(window.__agMpSmartV4=!0,'
    'window.__agMpH=(()=>{'
    'var MP="antigravity-android",'
    'KNOWN=["agy-video-studio","peakcut","agy-device-hub","agy-remotion","craft-anything","cli-anything","artex-audit","artex-recon","artex-defense","unity-android","game-studio","github","chrome-devtools-plugin","android-cli-plugin","science","agy-adb-bridge","agy-office-studio"],'
    'slug=id=>String(id||"").split("/").pop().trim(),'
    'isNatRaw=x=>!!(x&&(x._androidNative||String((x.source&&x.source.archive&&x.source.archive.url)||"").includes("Yhoanes/antigravity-android-plugins")||/-android$/i.test(String(x.version||"").trim()))),'
    'normItem=(x,force)=>{if(!x)return x;var sl=slug(x.id);if(!force&&!isNatRaw(x))return Object.assign({},x,{_slug:sl});return Object.assign({},x,{marketplace:MP,id:MP+"/plugin/"+sl,_androidNative:!0,_slug:sl})},'
    'isNatSlug=(sl,cat)=>!!sl&&(KNOWN.includes(sl)||!!(cat&&cat._natBySlug&&cat._natBySlug.has(sl))),'
    'findItem=(id,cat)=>{if(!cat||!id)return null;var sl=slug(id);return(cat._byId&&cat._byId.get(id))||(cat._byId&&cat._byId.get(MP+"/plugin/"+sl))||(cat._bySlug&&cat._bySlug.get(sl))||null},'
    'findDetail=(id,cat)=>{if(!cat||!id)return null;var sl=slug(id),d=cat.details||{};if(d[id])return d[id];if(d[MP+"/plugin/"+sl])return d[MP+"/plugin/"+sl];if(d[sl])return d[sl];var it=findItem(id,cat);return it?{customization:it}:null},'
    'parseVer=v=>{var s=String(v||"").trim().replace(/^v/i,"");if(!s)return null;var di=s.indexOf("-"),core=di>=0?s.slice(0,di):s,pre=di>=0?s.slice(di+1):"",ps=core.split(".").map(x=>/^\\d+$/.test(x)?parseInt(x,10):NaN);if(!ps.length||ps.some(x=>isNaN(x)))return null;var rm=pre.match(/(?:^|-)r(\\d+)$/i);return{p:ps,r:rm?parseInt(rm[1],10):-1}},'
    'shouldUpd=(iv,cv)=>{var a=String(iv||"").trim(),b=String(cv||"").trim();if(!b||a===b)return!1;var aA=/-android$/i.test(a),bA=/-android$/i.test(b);if(bA&&!aA)return!0;if(aA&&!bA)return!1;var pa=parseVer(a),pb=parseVer(b);if(!pa||!pb)return!1;for(var i=0,len=Math.max(pa.p.length,pb.p.length);i<len;i++){var av=pa.p[i]||0,bv=pb.p[i]||0;if(bv!==av)return bv>av}if(pa.r>=0&&pb.r>=0)return pb.r>pa.r;if(pa.r<0&&pb.r>=0)return!0;return!1},'
    'stripPriv=x=>{var c=Object.assign({},x);delete c._androidNative;delete c._slug;return c},'
    'loadCatalog=()=>{if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;window.__agMpCatalogPromise=(async()=>{'
    'var base={featured:[],search:{customizations:[],groups:[]},details:{}},remLoaded=!1;'
    'try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}'
    'var rem=null;'
    'try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);tid&&clearTimeout(tid);if(r2.ok){var j=await r2.json();if(j&&typeof j==="object"){rem=j;remLoaded=!0}}}catch(_e2){}'
    'var rc=(rem&&rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],bySlug=new Map,natBySlug=new Map,byId=new Map,items=[],rSlugs=new Set;'
    'for(var rx of rc){var rn=normItem(rx,!0),rs=rn._slug;if(!rs)continue;rSlugs.add(rs);if(!bySlug.has(rs)){bySlug.set(rs,rn);natBySlug.set(rs,rn);byId.set(rn.id,rn);if(rx.id)byId.set(rx.id,rn);items.push(rn)}}'
    'for(var bx of bc){var bs=slug(bx.id);if(!bs||rSlugs.has(bs))continue;var bn=normItem(bx,!1);if(!bySlug.has(bs)){bySlug.set(bs,bn);if(bn._androidNative)natBySlug.set(bs,bn);byId.set(bn.id,bn);if(bx.id)byId.set(bx.id,bn);items.push(bn)}}'
    'var rg=(rem&&rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg.map(x=>x.id)),groups=rg.concat(bg.filter(x=>!rgIds.has(x.id))).map(g=>Object.assign({},g,{memberIds:(g.memberIds||[]).map(mid=>{var msl=slug(mid);return natBySlug.has(msl)?MP+"/plugin/"+msl:mid})})),'
    'det={},rawDet=Object.assign({},base.details||{},(rem&&rem.details)||{});'
    'for(var dk in rawDet){if(!Object.prototype.hasOwnProperty.call(rawDet,dk))continue;var dv=rawDet[dk],dCust=dv&&dv.customization,dsl=slug(dCust?dCust.id:dk),rDet=rem&&rem.details,remHasDet=!!(rDet&&(rDet[dk]||rDet[dsl]||rDet[MP+"/plugin/"+dsl]||rDet["antigravity-plugins-official/plugin/"+dsl])),dn=dCust?Object.assign({},dv,{customization:(remLoaded&&rSlugs.has(dsl)&&!remHasDet)?natBySlug.get(dsl):normItem(dCust,natBySlug.has(dsl))}):dv;det[dk]=dn;if(dsl){if(!det[dsl]||natBySlug.has(dsl))det[dsl]=dn;if(natBySlug.has(dsl))det[MP+"/plugin/"+dsl]=dn}}'
    'var bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");'
    'window.__agMpCatalog={schema:1,featured:bf,search:{customizations:items,groups:groups},details:det,_bySlug:bySlug,_natBySlug:natBySlug,_byId:byId,_remoteLoaded:remLoaded};'
    'return window.__agMpCatalog})();return window.__agMpCatalogPromise};'
    'return{MP,KNOWN,slug,isNatRaw,normItem,isNatSlug,findItem,findDetail,shouldUpd,stripPriv,loadCatalog}})(),'
    'window.__agLoadMarketplaceCatalog=window.__agMpH.loadCatalog);'
)

NEW_MP_BLOCK_V4 = (
    'searchMarketplace:async z=>{' + _MP_V4_INIT
    + 'var H=window.__agMpH,_SMR=yia.file.messages.find(m=>m.name==="SearchMarketplaceResponse"),_q=(z.query??"").trim().toLowerCase(),_gid=z.groupId??"",_pt=z.pageToken??"",_mpName=z.marketplace??"";'
    'if(_mpName&&_mpName!=="default"){try{return await n(B=>B.searchMarketplace(Bc(yia,{query:z.query??"",groupId:_gid,pageToken:_pt,marketplace:_mpName})))}catch(_ce){return Pf(_SMR,{customizations:[],groups:[]},{ignoreUnknownFields:!0})}}'
    'var [_cat,_sr]=await Promise.all([H.loadCatalog().catch(()=>null),_gid==="built-for-android"?Promise.resolve(null):n(B=>B.searchMarketplace(Bc(yia,{query:z.query??"",groupId:_gid,pageToken:_pt,marketplace:_mpName}))).catch(()=>null)]);'
    'try{var _allCat=(_cat&&_cat.search&&_cat.search.customizations)||[],_allGrps=(_cat&&_cat.search&&_cat.search.groups)||[],_hasLive=!!(_sr&&_sr.customizations&&_sr.customizations.length>0),_natList=_allCat.filter(x=>x._androidNative);'
    'if(_pt&&_hasLive){var _natBySl=new Map;if(_natList.length>0){var _natMsg=Pf(_SMR,{customizations:_natList,groups:[]},{ignoreUnknownFields:!0});for(var _nmIt of(_natMsg.customizations||[]))_natBySl.set(H.slug(_nmIt.id),_nmIt)}var _pSeen=new Set,_pOut=[];for(var _pit of _sr.customizations){var _psl=H.slug(_pit.id),_prep=_natBySl.get(_psl)||_pit,_pk=_psl||_prep.id;if(!_pSeen.has(_pk)){_pSeen.add(_pk);_pOut.push(_prep)}}_sr.customizations=_pOut;return _sr}'
    'var _srcItems=_hasLive?_natList:_allCat,_srcGrps=_hasLive?_allGrps.filter(x=>x.id==="built-for-android"||x._androidNative):_allGrps;'
    'if(_gid){var _g=_allGrps.find(x=>x.id===_gid),_gSlugs=_g?new Set((_g.memberIds||[]).map(H.slug)):null;_srcItems=_gSlugs?_srcItems.filter(x=>_gSlugs.has(H.slug(x.id))):[]}'
    'if(_q){_srcItems=_srcItems.filter(x=>(x.displayName||"").toLowerCase().includes(_q)||(x.id||"").toLowerCase().includes(_q)||(x.description||"").toLowerCase().includes(_q))}'
    'var _localMsg=Pf(_SMR,{customizations:_srcItems,groups:_q||_gid?[]:_srcGrps},{ignoreUnknownFields:!0});'
    'if(_hasLive){var _fullNatMsg=Pf(_SMR,{customizations:_natList,groups:[]},{ignoreUnknownFields:!0}),_fullNatBySl=new Map((_fullNatMsg.customizations||[]).map(x=>[H.slug(x.id),x])),_seenSl=new Set((_localMsg.customizations||[]).map(x=>H.slug(x.id)||x.id)),_merged=(_localMsg.customizations||[]).slice();'
    'for(var _it of _sr.customizations){var _isl=H.slug(_it.id),_rep=_fullNatBySl.get(_isl)||_it,_rk=_isl||_rep.id;if(!_seenSl.has(_rk)){_seenSl.add(_rk);_merged.push(_rep)}}'
    'var _gSeen=new Set((_localMsg.groups||[]).map(x=>x.id)),_mGrps=_q||_gid?[]:(_localMsg.groups||[]).slice();'
    'if(!_q&&!_gid&&_sr.groups){for(var _gp of _sr.groups){if(!_gSeen.has(_gp.id)){_gSeen.add(_gp.id);_mGrps.push(_gp)}}}'
    '_localMsg.customizations=_merged;_localMsg.groups=_mGrps;_localMsg.nextPageToken=_sr.nextPageToken||""}'
    'return _localMsg}catch(_e2){return _sr||Pf(_SMR,{customizations:[],groups:[]},{ignoreUnknownFields:!0})}},'
    'listCustomMarketplaces:async()=>n(z=>z.listCustomMarketplaces(Bc(Aia,{}))),'
    'addCustomMarketplace:async z=>n(B=>B.addCustomMarketplace(Bc(Bia,{source:z.source,gitRef:z.gitRef??"",sparsePaths:z.sparsePaths??[],autoSync:z.autoSync??!1,validateOnly:z.validateOnly??!1}))),'
    'syncCustomMarketplace:async z=>n(B=>B.syncCustomMarketplace(Bc(Cia,{name:z.name}))),'
    'removeCustomMarketplace:async z=>n(B=>B.removeCustomMarketplace(Bc(Dia,{name:z.name}))),'
    'getMarketplaceCustomization:async z=>{' + _MP_V4_INIT
    + 'var H=window.__agMpH,_GCR=Jia.file.messages.find(m=>m.name==="GetMarketplaceCustomizationResponse"),_cat=await H.loadCatalog().catch(()=>null),_localItem=H.findItem(z.id,_cat),_localDet=H.findDetail(z.id,_cat);'
    'if((_localItem&&_localItem._androidNative)||(_localDet&&_localDet.customization&&_localDet.customization._androidNative)){return Pf(_GCR,_localDet||{customization:_localItem},{ignoreUnknownFields:!0})}'
    'try{var _gr=await n(B=>B.getMarketplaceCustomization(Bc(Jia,{id:z.id,includePreview:z.includePreview??!1})));if(_gr&&_gr.customization)return _gr}catch(_e){}'
    'return Pf(_GCR,_localDet||{},{ignoreUnknownFields:!0})},'
    'getMarketplaceBundles:async z=>{var _GBR=xia.file.messages.find(m=>m.name==="GetMarketplaceBundlesResponse");try{return await n(B=>B.getMarketplaceBundles(Bc(xia,{ids:z.ids??[]})))}catch(_e){return Pf(_GBR,{bundles:[],customizations:[]},{ignoreUnknownFields:!0})}},'
    'getMarketplaceFeatured:async()=>{' + _MP_V4_INIT
    + 'var H=window.__agMpH,_GFR=zia.file.messages.find(m=>m.name==="GetMarketplaceFeaturedResponse");'
    'try{var _fr=await n(z=>z.getMarketplaceFeatured(Bc(zia,{})));if(_fr&&_fr.featured&&_fr.featured.length>0)return _fr}catch(_e){}'
    'try{var _cat=await H.loadCatalog();return Pf(_GFR,{featured:((_cat&&_cat.featured)||[]).filter(x=>x.id!=="android-featured-hero"),customizations:(_cat&&_cat.search&&_cat.search.customizations)||[]},{ignoreUnknownFields:!0})}catch(_e2){return Pf(_GFR,{featured:[],customizations:[]},{ignoreUnknownFields:!0})}},'
    'getOnboardingPersonas:async()=>n(z=>z.getOnboardingPersonas(Bc(Eia,{}))),'
    'detectExternalAgentMigrations:async()=>n(z=>z.detectExternalAgentMigrations(Bc(Fia,{}))),'
    'importExternalAgentMigrations:async z=>n(B=>B.importExternalAgentMigrations(Bc(Gia,{selectedItemIds:z.selectedItemIds,selectedSessionIds:z.selectedSessionIds}))),'
    'getMarketplacePluginUpdates:async z=>{' + _MP_V4_INIT
    + 'var H=window.__agMpH,_GUR=Hia.file.messages.find(m=>m.name==="GetMarketplacePluginUpdatesResponse"),'
    '[_cat,_ur]=await Promise.all([H.loadCatalog().catch(()=>null),n(B=>B.getMarketplacePluginUpdates(Bc(Hia,{}),z?.signal?{signal:z.signal}:void 0)).catch(()=>null)]);'
    'var _res=_ur||Pf(_GUR,{updates:[],recentAutoUpdates:[]},{ignoreUnknownFields:!0});'
    'var _upd=(_res.updates||[]).filter(u=>{var psl=H.slug(u&&u.pluginId),csl=H.slug(u&&u.customization&&u.customization.id);return!H.isNatSlug(psl,_cat)&&!H.isNatSlug(csl,_cat)});'
    'var _auto=(_res.recentAutoUpdates||[]).filter(a=>{var psl=H.slug(a&&a.pluginId),csl=H.slug(a&&a.customizationId);return!H.isNatSlug(psl,_cat)&&!H.isNatSlug(csl,_cat)});'
    'var _andUpd=[];'
    'if(_cat&&_cat._remoteLoaded&&window.Android&&typeof window.Android.getInstalledPluginsJson==="function"){try{var _inst=JSON.parse(window.Android.getInstalledPluginsJson()||"{}");for(var _dn in _inst){if(!Object.prototype.hasOwnProperty.call(_inst,_dn)||!_cat._natBySlug.has(_dn))continue;var _ii=_inst[_dn]||{},_ci=_cat._natBySlug.get(_dn);if(H.shouldUpd(_ii.version,_ci.version)){var _cc=H.stripPriv(_ci);if(_ii.id&&_ii.marketplace){_cc.id=_ii.id;_cc.marketplace=_ii.marketplace}else{_cc.id=H.MP+"/plugin/"+_dn;_cc.marketplace=H.MP}_andUpd.push({pluginId:_dn,installedVersion:String(_ii.version||""),customization:_cc,owningBundleNames:[],addedMemberNames:[],removedMemberNames:[]})}}}catch(_ie){}}'
    'if(_andUpd.length>0){try{var _ex=Pf(_GUR,{updates:_andUpd,recentAutoUpdates:[]},{ignoreUnknownFields:!0});_upd=_upd.concat(_ex.updates||[])}catch(_pe){}}'
    '_res.updates=_upd;_res.recentAutoUpdates=_auto;return _res},'
    'dismissMarketplacePluginUpdates:async z=>n(B=>B.dismissMarketplacePluginUpdates(Bc(Iia,{ids:z?.ids??[]}))),'
    'installCustomization:async z=>{' + _MP_V4_INIT
    + 'var H=window.__agMpH,_ICR=Kia.file.messages.find(m=>m.name==="InstallCustomizationResponse"),_cat=await H.loadCatalog().catch(()=>null),_c=H.findItem(z.id,_cat),_pname=H.slug(z.id),_url=(_c&&_c.source&&_c.source.archive&&_c.source.archive.url)||"",_ver=(_c&&_c.version)||"1.0.0",_isNat=!!(_c&&_c._androidNative)||String(z.id||"").startsWith(H.MP+"/")||H.isNatSlug(_pname,_cat);'
    'if(_isNat&&window.Android&&window.Android.installMarketplacePlugin){try{var _njr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,H.MP+"/plugin/"+_pname,H.MP,_ver));await new Promise(r=>setTimeout(r,350));return Pf(_ICR,_njr,{ignoreUnknownFields:!0})}catch(_ne){}}'
    'try{var _ir=await n(B=>B.installCustomization(Bc(Kia,{id:z.id,bundleId:z.bundleId,isUpgrade:z.isUpgrade,excludedMemberIds:z.excludedMemberIds??[]})));if(_ir&&_ir.success){try{window.Android&&window.Android.postProcessInstalledPlugin&&window.Android.postProcessInstalledPlugin(_pname)}catch(_pe){}return _ir}}catch(_e){}'
    'try{if(window.Android&&window.Android.installMarketplacePlugin){var _mp=_isNat?H.MP:((_c&&_c.marketplace)||"antigravity-plugins-official"),_cid=_isNat?(H.MP+"/plugin/"+_pname):z.id,_jr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,_cid,_mp,_ver));await new Promise(r=>setTimeout(r,350));return Pf(_ICR,_jr,{ignoreUnknownFields:!0})}}catch(_e2){return Pf(_ICR,{success:!1,message:String(_e2)},{ignoreUnknownFields:!0})}'
    'return Pf(_ICR,{success:!1,message:"Marketplace install unavailable"},{ignoreUnknownFields:!0})},'
)


def apply_application_tab_patch(content):
    content = must_replace(
        content,
        'Shortcuts:e8,Voice:e8,Import:e8,App:{feature:{visible:!1},applyFirst:[{runtimeGating:{host:[ej.Electron,ej.Web.Desktop.RemoteControl,ej.Web.Mobile.RemoteControl]},feature:{visible:!0}}],important:[d8]}}',
        'Shortcuts:e8,Voice:e8,Import:e8,App:{feature:{visible:!0}}}',
        "App_visible_feature",
    )
    content = must_replace(
        content,
        'Nff={App:{feature:{visible:!1}}}',
        'Nff={App:{feature:{visible:!0}}}',
        "Nff_App_visible",
    )
    content = must_replace(
        content,
        'I.createElement(bX,{screen:"General"}),I.createElement(SWc,null),f&&I.createElement(I.Fragment,null,I.createElement(bX,{screen:"App"}),I.createElement(OWc,null))',
        'I.createElement(bX,{screen:"General"}),I.createElement(SWc,null),I.createElement("div",{id:"agy-application-settings-anchor",className:"flex flex-col gap-8 w-full"}),f&&I.createElement(I.Fragment,null,I.createElement(bX,{screen:"App"}),I.createElement(OWc,null))',
        "application_settings_anchor",
    )
    content = must_replace(
        content,
        'var dQc=({title:a})=>{var b=Nd().core.notificationService,c=(0,I.useCallback)(async()=>{var k=e,l=e;try{l(await k(b.openPreferences()))}finally{k()}},[b])',
        'var dQc=({title:a})=>{var b=Nd().core.notificationService,c=(0,I.useCallback)(async()=>{try{if(window.Android&&typeof window.Android.openAppSettings==="function"){window.Android.openAppSettings();return}}catch(_e){}var k=e,l=e;try{l(await k(b.openPreferences()))}finally{k()}},[b])',
        "app_notifications_android_settings",
    )
    return content


def apply_android_sandbox_capability_patch(content):
    return must_replace(
        content,
        "uOa=()=>Tqa()?!1:pt()||rOa()||tOa()",
        'uOa=()=>Tqa()||typeof window!=="undefined"&&window.Android||typeof navigator!=="undefined"&&navigator.userAgent.toLowerCase().includes("android")?!1:pt()||rOa()||tOa()',
        "uOa_android_sandbox_unsupported",
    )


def apply_lexical_composer_bidi_patch(content):
    return must_replace(
        content,
        "[&_p]:[unicode-bidi:plaintext] [&_li]:[unicode-bidi:plaintext]",
        "agy-lexical-composer",
        "lexical_composer_bidi_isolate",
    )


def apply_gemini_api_key_patch(content):
    content = must_replace(
        content,
        'geminiApiKeys:{feature:{enabled:!1},applyAll:[{runtimeGating:{host:[ej.Electron]},\nfeature:{enabled:!0}}],important:[{runtimeGating:{customFlag:"cli-hosted-session"},feature:null}]}',
        'geminiApiKeys:{feature:{enabled:!0},important:[{runtimeGating:{customFlag:"cli-hosted-session"},feature:null}]}',
        "geminiApiKeys_enabled",
    )
    content = must_replace(
        content,
        'function mOc({isActive:a,flushDraftRef:b}){var c=Tn(),d=XC(),f=Jl(),{logEvent:g}=yL(),h=vL().product.nameShort,k=wk().get("electronNativeFeature")?.relaunchApp,',
        'function mOc({isActive:a,flushDraftRef:b}){var c=Tn(),d=XC(),f=Jl(),{logEvent:g}=yL(),h=vL().product.nameShort,k=wk().get("electronNativeFeature")?.relaunchApp??(typeof window!=="undefined"&&window.Android&&typeof window.Android.relaunchApp==="function"?()=>Promise.resolve(window.Android.relaunchApp()):void 0),',
        "mOc_android_relaunchApp",
    )
    return content


def apply_plugin_oauth_and_pdf_patch(content):
    content = must_replace(
        content,
        'function Ngf(a){Fm(window,a,"_blank","noopener,noreferrer")}',
        'function Ngf(a){try{if(typeof a==="string"&&/^https?:\\/\\//i.test(a)&&typeof window!=="undefined"&&window.Android&&typeof window.Android.openUrl==="function"){window.Android.openUrl(a);return}}catch(_e){}Fm(window,a,"_blank","noopener,noreferrer")}',
        "Ngf_android_openUrl",
    )
    content = must_replace(
        content,
        'function up(a){typeof window!=="undefined"&&Fm(window,a,"_blank","noopener,noreferrer")}',
        'function up(a){if(typeof window!=="undefined"){try{if(typeof a==="string"&&/^https?:\\/\\//i.test(a)&&window.Android&&typeof window.Android.openUrl==="function"){window.Android.openUrl(a);return}}catch(_e){}Fm(window,a,"_blank","noopener,noreferrer")}}',
        "up_android_openUrl",
    )
    content = must_replace(
        content,
        'var p$e={feature:1,applyAll:[{runtimeGating:{host:[ej.Extension.VsCode],customFlag:"platform-web"},feature:2}],applyFirst:[{runtimeGating:{host:[ej.Web,ej.Extension.Cider]},feature:2}]};',
        'var p$e={feature:1};',
        "p$e_android_local_oauth_redirect",
    )
    content = must_replace(
        content,
        'function hDf({viewerRef:a,state:b,defaultFitMode:c,documentKey:d,setActiveFitMode:f,setIsInitialFitPending:g}){var h=(0,I.useRef)(null);(0,I.useEffect)(()=>{var k=',
        'function hDf({viewerRef:a,state:b,defaultFitMode:c,documentKey:d,setActiveFitMode:f,setIsInitialFitPending:g}){var h=(0,I.useRef)(null);(0,I.useEffect)(()=>{if(b?.error){g(!1);return}var k=',
        "pdf_error_unmask",
    )
    return content


def apply_notification_visibility_patch(content):
    return must_replace(
        content,
        'else if(typeof document==="undefined"||!document.hasFocus()){try{var g=new Notification(a.title',
        'else if(typeof document==="undefined"||document.visibilityState==="hidden"||!document.hasFocus()){try{var g=new Notification(a.title',
        "notification_visibility",
    )


def apply_settings_modal_gpu_and_lazy_patch(content):
    content = must_replace(
        content,
        '          @keyframes modalScaleIn {\\n            from { opacity: 0; transform: scale(0.95); }\\n            to { opacity: 1; transform: scale(1); }\\n          }\\n          .animate-modalFadeIn {\\n            animation: modalFadeIn 200ms cubic-bezier(0.16, 1, 0.3, 1) forwards;\\n          }\\n          .animate-backdropFadeIn {\\n            animation: modalFadeIn 200ms cubic-bezier(0.16, 1, 0.3, 1) forwards;\\n          }\\n          .animate-modalScaleIn {\\n            animation: modalScaleIn 200ms cubic-bezier(0.16, 1, 0.3, 1) forwards;\\n          }',
        '          @keyframes modalScaleIn {\\n            from { opacity: 0; transform: scale(0.95); }\\n            to { opacity: 1; transform: none; }\\n          }\\n          .animate-modalFadeIn {\\n            animation: modalFadeIn 200ms cubic-bezier(0.16, 1, 0.3, 1) forwards;\\n          }\\n          .animate-backdropFadeIn {\\n            animation: modalFadeIn 200ms cubic-bezier(0.16, 1, 0.3, 1) forwards;\\n          }\\n          .animate-modalScaleIn {\\n            animation: modalScaleIn 200ms cubic-bezier(0.16, 1, 0.3, 1);\\n          }',
        "modalScaleIn_release_transform",
    )
    content = must_replace(
        content,
        'l=I.useContext(aHc);f=sj("w-full bg-transparent",f?"h-full overflow-y-auto":"");',
        'l=I.useContext(aHc);f=sj("w-full bg-transparent",f&&l?"h-full overflow-y-auto":"");',
        "OW_avoid_nested_desktop_scroller",
    )
    content = must_replace(
        content,
        '(0,I.useEffect)(()=>{S&&R.fireEvent("settings_page_viewed",{extra:{screen:H}})},[R,S,H]);C=CM();',
        '(0,I.useEffect)(()=>{S&&R.fireEvent("settings_page_viewed",{extra:{screen:H}})},[R,S,H]);var _agVis=(0,I.useRef)(null);_agVis.current||(_agVis.current=new Set);_agVis.current.add(H);_agVis.current.add(d);var _agHas=W=>_agVis.current.has(W);C=CM();',
        "settings_visited_screens_tracker",
    )
    content = must_replace(
        content,
        'second:I.createElement("div",{className:"relative w-full h-full min-h-0 flex-grow flex flex-col"},I.createElement("div",{ref:x,onScroll:O,"data-testid":"settings-main-scroller",className:"flex w-full h-full overflow-auto min-h-0",style:{maskImage:L.top&&L.bottom?"linear-gradient(to bottom, transparent, black 8px, black calc(100% - 8px), transparent)":L.top?"linear-gradient(to bottom, transparent, black 8px)":\nL.bottom?"linear-gradient(to bottom, black calc(100% - 8px), transparent)":void 0}},I.createElement("div",{className:"grow w-full"},I.createElement(kFc,null),f?I.createElement(JWc,null):I.createElement(I.Fragment,null,g&&I.createElement("div",{style:{display:d==="Project General"||d==="Project Folders"||d==="Project Agent"?"block":"none"}},I.createElement(l0c,null)),I.createElement("div",{style:{display:H==="Account"?"block":"none"}},I.createElement(vKc,{isActive:a&&H==="Account"})),I.createElement("div",\n{style:{display:H==="General"?"block":"none"}},I.createElement(jXc,{isActive:H==="General"})),I.createElement("div",{style:{display:d==="Appearance"?"block":"none"}},I.createElement(JKc,null)),D&&I.createElement(D,{key:d,navigation:E}),m&&h&&I.createElement("div",{style:{display:d==="Jetski Chat"?"block":"none"}},I.createElement(h,null)),I.createElement("div",{style:{display:d==="Notifications"?"block":"none"}},I.createElement(fQc,null)),I.createElement("div",{style:{display:d==="Customizations"?\n"block":"none"}},I.createElement(bYc,null)),v&&I.createElement("div",{style:{display:d==="Browser"?"block":"none"}},I.createElement(yLc,null)),I.createElement("div",{style:{display:d==="Permissions"?"block":"none"}},I.createElement(LRc,{isActive:a&&d==="Permissions"})),u&&I.createElement("div",{style:{display:d==="Voice"?"block":"none"}},I.createElement(tTc,null)),q&&I.createElement("div",{style:{display:d==="Import"?"block":"none"}},I.createElement(dOc,{isActive:a&&d==="Import"})),l&&I.createElement("div",\n{style:{display:d==="Provide Feedback"?"block":"none"}},I.createElement(RNc,null)),I.createElement("div",{style:{display:d==="Shortcuts"?"block":"none"}},I.createElement(MSc,{isActive:d==="Shortcuts"})),r&&I.createElement("div",{style:{display:y&&d==="Models"?"block":"none"}},I.createElement(cQc,{isActive:a&&y&&d==="Models"})),t&&I.createElement("div",{style:{display:H==="Usage"?"block":"none"}},I.createElement(sTc,{isActive:a&&H==="Usage"})),I.createElement("div",{style:{display:d==="Developer"?\n"block":"none"}},I.createElement(wNc,null)),d==="Running"&&I.createElement(WRc,null),p&&H==="Credentials"&&I.createElement(bNc,null)),',
        'second:I.createElement("div",{className:"relative w-full h-full min-h-0 flex-grow flex flex-col"},I.createElement("div",{ref:x,onScroll:O,"data-testid":"settings-main-scroller",className:"block w-full h-full overflow-y-auto overflow-x-hidden min-h-0"},I.createElement("div",{className:"grow w-full"},I.createElement(kFc,null),f?I.createElement(JWc,null):I.createElement(I.Fragment,null,g&&(_agHas("Project General")||_agHas("Project Folders")||_agHas("Project Agent"))&&I.createElement("div",{style:{display:d==="Project General"||d==="Project Folders"||d==="Project Agent"?"block":"none"}},I.createElement(l0c,null)),_agHas("Account")&&I.createElement("div",{style:{display:H==="Account"?"block":"none"}},I.createElement(vKc,{isActive:a&&H==="Account"})),_agHas("General")&&I.createElement("div",{style:{display:H==="General"?"block":"none"}},I.createElement(jXc,{isActive:H==="General"})),_agHas("Appearance")&&I.createElement("div",{style:{display:d==="Appearance"?"block":"none"}},I.createElement(JKc,null)),D&&I.createElement(D,{key:d,navigation:E}),m&&h&&_agHas("Jetski Chat")&&I.createElement("div",{style:{display:d==="Jetski Chat"?"block":"none"}},I.createElement(h,null)),_agHas("Notifications")&&I.createElement("div",{style:{display:d==="Notifications"?"block":"none"}},I.createElement(fQc,null)),_agHas("Customizations")&&I.createElement("div",{style:{display:d==="Customizations"?"block":"none"}},I.createElement(bYc,null)),_agHas("Automations")&&I.createElement("div",{style:{display:d==="Automations"?"block":"none",paddingRight:"2.5rem"}},I.createElement(vLe,null)),v&&_agHas("Browser")&&I.createElement("div",{style:{display:d==="Browser"?"block":"none"}},I.createElement(yLc,null)),_agHas("Permissions")&&I.createElement("div",{style:{display:d==="Permissions"?"block":"none"}},I.createElement(LRc,{isActive:a&&d==="Permissions"})),u&&_agHas("Voice")&&I.createElement("div",{style:{display:d==="Voice"?"block":"none"}},I.createElement(tTc,null)),q&&_agHas("Import")&&I.createElement("div",{style:{display:d==="Import"?"block":"none"}},I.createElement(dOc,{isActive:a&&d==="Import"})),l&&_agHas("Provide Feedback")&&I.createElement("div",{style:{display:d==="Provide Feedback"?"block":"none"}},I.createElement(RNc,null)),_agHas("Shortcuts")&&I.createElement("div",{style:{display:d==="Shortcuts"?"block":"none"}},I.createElement(MSc,{isActive:d==="Shortcuts"})),r&&_agHas("Models")&&I.createElement("div",{style:{display:y&&d==="Models"?"block":"none"}},I.createElement(cQc,{isActive:a&&y&&d==="Models"})),t&&_agHas("Usage")&&I.createElement("div",{style:{display:H==="Usage"?"block":"none"}},I.createElement(sTc,{isActive:a&&H==="Usage"})),_agHas("Developer")&&I.createElement("div",{style:{display:d==="Developer"?"block":"none"}},I.createElement(wNc,null)),d==="Running"&&I.createElement(WRc,null),p&&H==="Credentials"&&I.createElement(bNc,null)),',
        "settings_scroller_unmask_lazy_tabs_and_automations",
    )
    return content


def apply_chat_conversation_gpu_and_viewport_patch(content):
    content = must_replace(
        content,
        'function nve(){return typeof CSS!=="undefined"&&typeof CSS.supports==="function"&&CSS.supports("-webkit-hyphens","none")}',
        'function nve(){return typeof window!=="undefined"&&(!!window.Android||typeof navigator!=="undefined"&&navigator.userAgent.toLowerCase().includes("android"))||typeof CSS!=="undefined"&&typeof CSS.supports==="function"&&CSS.supports("-webkit-hyphens","none")}',
        "lve_android_autoscroll_overlay_fade",
    )
    content = must_replace(
        content,
        "C=H=>{H!==x&&(x=H,l.style.maskImage=H,l.style.webkitMaskImage=H)},",
        'C=H=>{if(typeof window!=="undefined"&&window.Android)return;H!==x&&(x=H,l.style.maskImage=H,l.style.webkitMaskImage=H)},',
        "Mzd_android_skip_maskImage_surface",
    )
    content = must_replace(
        content,
        'function asa(){var a=typeof window!=="undefined"?window.visualViewport:null;if(a&&$ra(a)&&a.height>0&&!(a.height>=Math.max(typeof document!=="undefined"?document.documentElement?.clientHeight||0:0,window.innerHeight,a.height+a.offsetTop)-1))return a.height}',
        'function _agHasEditableFocus(){if(typeof document==="undefined")return!1;var b=document.activeElement;if(!b||b===document.body||b===document.documentElement)return!1;var c=(b.tagName||"").toUpperCase();return c==="INPUT"||c==="TEXTAREA"||b.isContentEditable===!0||!!(b.closest&&b.closest(\'[contenteditable="true"],[role="textbox"]\'))}function asa(){var a=typeof window!=="undefined"?window.visualViewport:null;if(a&&$ra(a)&&a.height>=140&&!(typeof window!=="undefined"&&window.Android&&(a.height<180||!_agHasEditableFocus()))&&!(a.height>=Math.max(typeof document!=="undefined"?document.documentElement?.clientHeight||0:0,window.innerHeight,a.height+a.offsetTop)-1))return a.height}',
        "asa_android_visualViewport_height_guard",
    )
    content = must_replace(
        content,
        'var Bk=new Set,Ck;function Dk(){csa();Bk.forEach(a=>{a()})}function dsa(a){var b=typeof window!=="undefined"?window.visualViewport:null;b&&Bk.size===0&&!Ck&&(csa(),b.addEventListener("resize",Dk),b.addEventListener("scroll",Dk),window.addEventListener("resize",Dk),Ck=()=>{b.removeEventListener("resize",Dk);b.removeEventListener("scroll",Dk);window.removeEventListener("resize",Dk)});Bk.add(a);return',
        'var Bk=new Set,Ck;function Dk(){csa();Bk.forEach(a=>{a()})}function _agFk(){Dk();setTimeout(Dk,0)}function dsa(a){var b=typeof window!=="undefined"?window.visualViewport:null;b&&Bk.size===0&&!Ck&&(csa(),b.addEventListener("resize",Dk),b.addEventListener("scroll",Dk),window.addEventListener("resize",Dk),window.addEventListener("focusin",_agFk),window.addEventListener("focusout",_agFk),Ck=()=>{b.removeEventListener("resize",Dk);b.removeEventListener("scroll",Dk);window.removeEventListener("resize",Dk);window.removeEventListener("focusin",_agFk);window.removeEventListener("focusout",_agFk)});Bk.add(a);return',
        "dsa_focus_recheck_visualViewport",
    )
    content = must_replace(
        content,
        'className:"relative w-screen h-[100dvh] overflow-hidden"',
        'className:"relative w-screen h-full h-[100dvh] overflow-hidden"',
        "root_container_h_full_fallback",
    )
    content = must_replace(
        content,
        'className:"flex flex-col items-center justify-center h-[100dvh] p-10 bg-editor text-foreground"',
        'className:"flex flex-col items-center justify-center h-full h-[100dvh] p-10 bg-editor text-foreground"',
        "error_screen_h_full_fallback",
    )
    content = must_replace(
        content,
        'className:"flex h-[100dvh] w-screen flex-col overflow-hidden bg-background"',
        'className:"flex h-full h-[100dvh] w-screen flex-col overflow-hidden bg-background"',
        "standalone_terminal_h_full_fallback",
    )
    content = must_replace(
        content,
        'height:C||A?`calc(100dvh - ${C+A}px)`:"100dvh"',
        "height:C||A?`calc(100${_agDU} - ${C+A}px)`:`100${_agDU}`",
        "inline_style_calc_100dvh",
    )
    content = must_replace(
        content,
        'style:{height:"100dvh",width:"100vw"}',
        'style:{height:`100${_agDU}`,width:"100vw"}',
        "inline_style_100dvh",
    )
    content = must_replace(
        content,
        '"var(--fastpick-max-list-h, min(50vh, calc(100dvh - 5rem)))"',
        '`var(--fastpick-max-list-h, min(50vh, calc(100${_agDU} - 5rem)))`',
        "inline_style_fastpick_100dvh",
    )
    content = must_replace(content, '"95dvh"', '`95${_agDU}`', "inline_95dvh", expected_count=1)
    content = must_replace(content, '"90dvh"', '`90${_agDU}`', "inline_90dvh", expected_count=1)
    content = must_replace(content, '"85dvh"', '`85${_agDU}`', "inline_85dvh", expected_count=3)
    content = must_replace(content, '"80dvh"', '`80${_agDU}`', "inline_80dvh", expected_count=2)
    content = must_replace(content, '"75dvh"', '`75${_agDU}`', "inline_75dvh", expected_count=1)
    content = must_replace(
        content,
        'style:{scrollbarWidth:"none",msOverflowStyle:"none",maskImage:d,WebkitMaskImage:d}},a)};uJ.displayName="VerticalScrollFade";',
        'style:{scrollbarWidth:"none",msOverflowStyle:"none"}},a)};uJ.displayName="VerticalScrollFade";',
        "VerticalScrollFade_no_gpu_mask",
    )
    content = must_replace(content, 'ta-testid":"conversation-list-sidebar",["data-sidebar-scroll-container"]:l?void 0:"true",\nclassName:sj("relative w-full",!l&&"h-full overflow-y-auto overscroll-none outline-none",h),style:{maskImage:!l&&sa.bottom&&lb.length===0?"linear-gradient(to bottom, black calc(100% - 32px), transparent)":void 0}},', 'ta-testid":"conversation-list-sidebar",["data-sidebar-scroll-container"]:l?void 0:"true",\nclassName:sj("relative w-full",!l&&"h-full overflow-y-auto overscroll-none outline-none",h)},', "conversation_list_sidebar_no_gpu_mask")
    content = must_replace(content, 'tabIndex:-1,onScroll:h,className:sj("relative flex-1 min-h-0 overflow-y-auto outline-none flex flex-col",!b&&"py-3"),style:{gap:b?void 0:A,maskImage:y&&g.bottom?"linear-gradient(to bottom, transparent, black 24px, black calc(100% - 24px), transparent)":y?"linear-gradient(to bottom, transparent, black 24px)":g.bottom?"linear-gradient(to bottom, black calc(100% - 24px), transparent)":void 0}},', 'tabIndex:-1,onScroll:h,className:sj("relative flex-1 min-h-0 overflow-y-auto outline-none flex flex-col",!b&&"py-3"),style:{gap:b?void 0:A}},', "sidebar_scroll_container_no_gpu_mask")
    content = must_replace(content, 'I.createElement("div",{ref:n,onScroll:Q,className:"w-full h-full overflow-y-auto",style:{contain:"strict",\nmaskImage:d}},', 'I.createElement("div",{ref:n,onScroll:Q,className:"w-full h-full overflow-y-auto",style:{contain:"strict"}},', "KEe_command_scroller_no_gpu_mask")
    content = must_replace(content, 'I.createElement("div",{className:"absolute inset-0 z-40 bg-black/40",style:{opacity:h?1:0,\npointerEvents:h?"auto":"none",transition:ba?void 0:"opacity 300ms var(--ease-expo-out)"},onClick:()=>la($Ma(!1)),"aria-hidden":"true","data-browser-occluder":h?"true":void 0,"data-testid":"sidebar-popover-backdrop"}),I.createElement("div",{className:"surface-opaque absolute inset-y-0 left-0 z-50 flex flex-col bg-background border-r border-border shadow-xl max-w-[85%]",style:{width:g,transform:h?"translateX(0)":"translateX(-100%)",pointerEvents:h?"auto":"none",transition:ba?void 0:"transform 300ms var(--ease-expo-out)"},\nrole:"dialog","aria-modal":"true","aria-hidden":!h},a)', 'I.createElement("div",{className:"absolute inset-0 z-40 bg-black/40",style:{opacity:h?1:0,visibility:h?"visible":"hidden",\npointerEvents:h?"auto":"none",transition:ba?void 0:h?"opacity 300ms var(--ease-expo-out), visibility 0s":"opacity 300ms var(--ease-expo-out), visibility 0s 300ms"},onClick:()=>la($Ma(!1)),"aria-hidden":"true","data-browser-occluder":h?"true":void 0,"data-testid":"sidebar-popover-backdrop"}),I.createElement("div",{className:"surface-opaque absolute inset-y-0 left-0 z-50 flex flex-col bg-background border-r border-border shadow-xl max-w-[85%]",style:{width:g,visibility:h?"visible":"hidden",transform:h?"translateX(0)":"translateX(-100%)",pointerEvents:h?"auto":"none",transition:ba?void 0:h?"transform 300ms var(--ease-expo-out), visibility 0s":"transform 300ms var(--ease-expo-out), visibility 0s 300ms"},\nrole:"dialog","aria-modal":"true","aria-hidden":!h},a)', "mobile_sidebar_drawer_hidden_when_closed")
    content = must_replace(
        content,
        'className:"relative self-stretch flex-grow basis-0 min-h-0",style:m.scrollArea',
        'className:"relative self-stretch flex-grow basis-0 min-h-0 flex flex-col",style:m.scrollArea',
        "Dve_conversation_scrollArea_flex_col",
    )
    content = must_replace(
        content,
        'style:{...z.style,containerType:"size"}',
        'style:{...z.style,containerType:_agNoCqh?"normal":"size"}',
        "ove_autoscroll_viewport_containerType_guard",
    )
    content = must_replace(
        content,
        "function ixd(a){return`calc(75cqh - ${a}px)`}",
        "function ixd(a){return`calc(75${_agCU} - ${a}px)`}",
        "ixd_cqh_fallback",
    )
    content = must_replace(
        content,
        'minHeight:"50cqh"',
        "minHeight:`50${_agCU}`",
        "minHeight_50cqh_fallback",
    )
    content = must_replace(
        content,
        "height:`calc(100cqh - ${E.reservedOffsetPx}px)`",
        "height:`calc(100${_agCU} - ${E.reservedOffsetPx}px)`",
        "detached_spacer_100cqh_fallback",
    )
    content = must_replace(
        content,
        'a=h?I.createElement(eAc,{ref:n,onScroll:q,className:sj("p-1 overflow-auto flex-1 flex flex-col overscroll-y-none w-full min-h-0 gap-px max-h-60",f&&"scrollbar-none"),style:{maskImage:p.top&&p.bottom?"linear-gradient(to bottom, transparent, black 10%, black 90%, transparent)":\np.top?"linear-gradient(to bottom, transparent, black 10%)":p.bottom?"linear-gradient(to bottom, black 90%, transparent)":void 0}},a)',
        'a=h?I.createElement(eAc,{ref:n,onScroll:q,className:sj("p-1 overflow-auto flex-1 flex flex-col overscroll-y-none w-full min-h-0 gap-px max-h-60",f&&"scrollbar-none")},a)',
        "qV_select_scroller_no_gpu_mask",
    )
    content = must_replace(
        content,
        'I.createElement(vAc,{value:a,defaultValue:b,\nonValueChange:H=>{H!==null&&E(H)},open:y,onOpenChange:D,onOpenChangeComplete:h},r)',
        'I.createElement(vAc,{modal:!1,value:a,defaultValue:b,\nonValueChange:H=>{H!==null&&E(H)},open:y,onOpenChange:D,onOpenChangeComplete:h},r)',
        "oV_select_non_modal",
    )
    content = must_replace(
        content,
        'I.createElement(sAc,{sideOffset:d,alignItemWithTrigger:g,side:c,align:t,className:"z-[6000]"},I.createElement(nAc,{"data-select-popup":"",className:sj("agy-overlay surface-glass border rounded-lg bg-card text-foreground no-focus-ring flex flex-col shadow-md",\n"animate-slideIn origin-top-left overflow-hidden",b)}',
        'I.createElement(sAc,{positionMethod:"fixed",sideOffset:d,alignItemWithTrigger:g,side:c,align:t,className:"z-[6000]"},I.createElement(nAc,{"data-select-popup":"",className:sj("agy-overlay surface-glass border rounded-lg bg-card text-foreground no-focus-ring flex flex-col shadow-md",\n"overflow-hidden",b)}',
        "qV_select_fixed_no_slide_distort",
    )
    return content


def apply_cloud_stream_retry_patch(content):
    return must_replace(
        content,
        "if(Wda(H)){if(B++,B>=5){try{x?.(H,b)}catch(M){}u?.(String(H));k=!1}}",
        "if(Wda(H)){if(B++,B>=20){try{x?.(H,b)}catch(M){}u?.(String(H));k=!1}}",
        "Xda_cloud_not_found_retry_limit",
    )


def apply_cloud_visibility_and_has_guard_patch(content):
    content = must_replace(
        content,
        'return l?.cloud?!(!m||!d.has(m)):k||!m||m==="outside-of-project"||c.has(m)',
        'return l?.cloud?(!m||m==="outside-of-project"||f||d.has(m)||c.has(m)||k):k||!m||m==="outside-of-project"||c.has(m)',
        "Aze_show_cloud_conversations",
    )
    content = must_replace(
        content,
        'L=(0,I.useCallback)(()=>b.current?.querySelectorAll(\'[data-step-list] > :not([data-step-rows]):not(:has([data-step-rows])):not([role="separator"]), [data-step-rows] > :not([role="separator"])\')??[],[b])',
        'L=(0,I.useCallback)(()=>{var ha=b.current;if(!ha)return[];try{return ha.querySelectorAll(\'[data-step-list] > :not([data-step-rows]):not(:has([data-step-rows])):not([role="separator"]), [data-step-rows] > :not([role="separator"])\')}catch(_e){return Array.from(ha.querySelectorAll(\'[data-step-list] > :not([data-step-rows]):not([role="separator"]), [data-step-rows] > :not([role="separator"])\')).filter(_el=>_el.parentElement?.hasAttribute("data-step-rows")||!_el.querySelector("[data-step-rows]"))}},[b])',
        "bte_guard_has_selector",
    )
    content = must_replace(
        content,
        'scrollIntoViewQuery:ra?\'[data-testid="side-panel-pending-terminal-tab"]\':Ta?`.agy-aux-tab:has(> [data-tab-id="${CSS.escape(Ta)}"])`:',
        'scrollIntoViewQuery:ra?\'[data-testid="side-panel-pending-terminal-tab"]\':Ta?(_agHasSup?`.agy-aux-tab:has(> [data-tab-id="${CSS.escape(Ta)}"])`:`[data-tab-id="${CSS.escape(Ta)}"]`):',
        "auxPane_guard_has_selector",
    )
    return content


def apply_official_i18n_patch(content):
    # 1. Unlock upstream i18n feature unconditionally on Android local host
    content = must_replace(
        content,
        'i18n:{feature:{enabled:!1},applyFirst:[{runtimeGating:{host:[ej.Electron.GeminiApp]},feature:{enabled:!1}}],applyAll:[{runtimeGating:{host:[ej.Electron,ej.Web.Desktop.RemoteControl,ej.Web.Mobile.RemoteControl],userCohort:["google",\n"external"],customFlag:"enable-i18n"},feature:{enabled:!0}},{runtimeGating:{customFlag:"cli-hosted-session"},feature:{enabled:!1}}]}',
        'i18n:{feature:{enabled:!0}}',
        "i18n_feature_enabled",
    )
    # 2. Boot i18n enabled regardless of Mendel experiment response
    content = must_replace(
        content,
        'async function s7e(a,b,c){var d=e,f=e;try{if(c){let g=f(await d(b().catch(()=>{})));if(g){let h=Sra(g,"enable-i18n",zk(!0,!1));if(h!==void 0)return h}f(await d(a.initPromise));return a.getExperimentEnabled("enable-i18n")}f(await d(a.initPromise));if(zk(!1)){let g=f(await d(b().catch(()=>{})));if(g){let h=Sra(g,"enable-i18n",!0);if(h!==void 0)return h}}return a.getExperimentEnabled("enable-i18n")}finally{d()}}',
        'async function s7e(){return!0}',
        "s7e_always_enable_i18n",
    )
    # 3. Never let Mendel disable i18n after boot
    content = must_replace(
        content,
        'a.setEnabled(!1,C)',
        'a.setEnabled(!0,C)',
        "v7e_keep_i18n_enabled",
    )
    # 4. Load persisted or system locale immediately at startup
    content = must_replace(
        content,
        'autoSwitchMode:"post_tos"',
        'autoSwitchMode:"immediate"',
        "p6e_autoSwitchMode_immediate",
    )
    # 5. Add Arabic (ar / العربية) to upstream supported locales & display names (= 31 languages)
    content = must_replace(
        content,
        'var V5e="en en-XA fr de it ',
        'var V5e="en en-XA ar fr de it ',
        "V5e_add_arabic",
    )
    content = must_replace(
        content,
        'FHe=new Map([["en-xa","English (Pseudo-Accents)"],["si",',
        'FHe=new Map([["en-xa","English (Pseudo-Accents)"],["ar","\u0627\u0644\u0639\u0631\u0628\u064a\u0629"],["si",',
        "FHe_add_arabic_label",
    )
    # 6. Keep document.documentElement.dir="ltr" so Tailwind drawers/layout never mirror brokenly;
    #    ui_i18n engine.js handles proven Arabic BiDi/RTL typography & composer direction.
    content = must_replace(
        content,
        'function R7(a,b){a&&(a.lang=b,a.dir=R5e.test(b)?"rtl":"ltr")}',
        'function R7(a,b){a&&(a.lang=b,a.dir="ltr")}',
        "R7_keep_ltr_shell_for_arabic_bidi",
    )
    # 7. Fall back to Android's persisted __AG_LANG__ when upgrading from v2.43.3 before agy.locale exists
    content = must_replace(
        content,
        'function S5e(a,b){if(!a)return null;try{return b(a.get("agy.locale"))}catch(c){',
        'function S5e(a,b){if(!a)return typeof window!=="undefined"&&window.__AG_LANG__&&window.__AG_LANG__!=="auto"?b(window.__AG_LANG__):null;try{var _v=a.get("agy.locale");return _v?b(_v):typeof window!=="undefined"&&window.__AG_LANG__&&window.__AG_LANG__!=="auto"?b(window.__AG_LANG__):null}catch(c){',
        "S5e_migrate_android_lang",
    )
    # 8. Notify Android UI i18n bridge whenever upstream locale/preference updates
    content = must_replace(
        content,
        'if(P){p={locale:n.locale,preference:n.preference,enabled:n.enabled};for(let Q of q)Q()}',
        'if(P){p={locale:n.locale,preference:n.preference,enabled:n.enabled};try{n.enabled&&typeof window!=="undefined"&&typeof window.__agOnUpstreamLocaleChanged==="function"&&window.__agOnUpstreamLocaleChanged(n.locale,n.preference,!1)}catch(_le){}for(let Q of q)Q()}',
        "T5e_notify_android_locale_change",
    )
    content = must_replace(
        content,
        'function f(O,\nP){u=!0;try{P===null?O.remove("agy.locale"):O.store("agy.locale",P)}',
        'function f(O,\nP){u=!0;try{P===null?O.remove("agy.locale"):O.store("agy.locale",P);typeof window!=="undefined"&&typeof window.__agOnUpstreamLocaleChanged==="function"&&window.__agOnUpstreamLocaleChanged(n.locale,P,!0)}',
        "T5e_persist_sync_android_locale",
    )
    # 9. Do not re-run defaultCollapsed sidebar close every time N5d remounts on locale change
    content = must_replace(
        content,
        'P=(0,I.useRef)(!1);(0,I.useEffect)(()=>{!P.current&&r&&(P.current=!0,r.defaultCollapsed&&O($Ma(!1)))},[O,r]);',
        'P=(0,I.useRef)(!1);(0,I.useEffect)(()=>{!P.current&&r&&(P.current=!0,typeof window!=="undefined"&&!window.__agSidebarDefaultInit&&(window.__agSidebarDefaultInit=!0,r.defaultCollapsed&&O($Ma(!1))))},[O,r]);',
        "preserve_sidebar_on_locale_remount",
    )
    # 10. Do not re-run tHe initial responsiveBreakpointCrossed auto-collapse when N5d remounts on locale change
    content = must_replace(
        content,
        'var tHe=()=>{var a=Kl();(0,I.useEffect)(()=>{if(typeof window!=="undefined"&&window.matchMedia){var b=window.matchMedia("(max-width: 768px)"),c=d=>{a(cNa({isNarrow:d.matches}))};c(b);b.addEventListener("change",c);return()=>{b.removeEventListener("change",c)}}},[a])};',
        'var tHe=()=>{var a=Kl();(0,I.useEffect)(()=>{if(typeof window!=="undefined"&&window.matchMedia){var b=window.matchMedia("(max-width: 768px)"),c=d=>{a(cNa({isNarrow:d.matches}))};typeof window!=="undefined"&&!window.__agResponsiveBreakpointInit&&(window.__agResponsiveBreakpointInit=!0,c(b));b.addEventListener("change",c);return()=>{b.removeEventListener("change",c)}}},[a])};',
        "preserve_sidebar_on_locale_remount_tHe",
    )
    return content


def apply_official_remote_control_patch(content):
    # 1. Unlock official Remote Control section inside Settings -> Environments (Credentials)
    content = must_replace(
        content,
        'remoteControl:{feature:{available:!1,sessionVisibilityEnabled:!1},applyAll:[{runtimeGating:{customFlag:"remote-control-setting-enabled",host:[ej.Electron,ej.Web.Desktop.RemoteControl,ej.Web.Mobile.RemoteControl]},feature:{available:!0}},{runtimeGating:{customFlag:"remote-control-session-visibility",host:[ej.Electron]},feature:{sessionVisibilityEnabled:!0}},{runtimeGating:{userCohort:["enterprise"],host:[ej.Electron]},feature:{sessionVisibilityEnabled:!0}}]}',
        'remoteControl:{feature:{available:!0,sessionVisibilityEnabled:!0}}',
        "remoteControl_feature_enabled",
    )
    # 2. Mount #agy-remote-host-mode-anchor inside official #remote-control vW card
    content = must_replace(
        content,
        'I.createElement(mMc,{isOpen:C==="pairing"&&A,onClose:()=>{z(void 0)}})))))}',
        'I.createElement(mMc,{isOpen:C==="pairing"&&A,onClose:()=>{z(void 0)}})),I.createElement("div",{id:"agy-remote-host-mode-anchor",className:"w-full"}))))}',
        "rMc_host_mode_anchor",
    )
    return content


def apply_terminal_extrakeys_patch(content):
    # 1. Allow sticky CTRL/ALT extra-keys bar to transform soft-keyboard characters sent via b.input(Y)
    content = must_replace(
        content,
        'C=(0,I.useRef)(null),z=(0,I.useCallback)(Y=>b.input(Y),[b]),',
        'C=(0,I.useRef)(null),z=(0,I.useCallback)(Y=>{try{typeof window!=="undefined"&&typeof window.__agTransformTermInput==="function"&&(Y=window.__agTransformTermInput(b.terminalId,Y))}catch(_te){}b.input(Y)},[b]),',
        "LCe_input_sticky_mod_hook",
    )
    # 2. Register terminal send/focus handle in window.__agTermRegistry
    content = must_replace(
        content,
        '(0,I.useEffect)(()=>{G&&typeof document!=="undefined"&&document.hasFocus()&&C.current?.focus()},[G]);',
        '(0,I.useEffect)(()=>{G&&typeof document!=="undefined"&&document.hasFocus()&&C.current?.focus()},[G]);(0,I.useEffect)(()=>{if(typeof window==="undefined")return;var reg=window.__agTermRegistry||(window.__agTermRegistry={});reg[b.terminalId]={send:z,focus:()=>{try{D?.focus()}catch(_fe){}},getXterm:()=>D};return()=>{if(reg[b.terminalId]&&reg[b.terminalId].send===z)delete reg[b.terminalId]}},[b.terminalId,z,D]);',
        "LCe_register_term_handle",
    )
    # 3. Flex-column layout so xterm ResizeObserver shrinks cleanly when extra-keys bar is visible
    content = must_replace(
        content,
        'I.createElement("div",{"data-testid":"terminal-active",className:"w-full h-full relative px-3 py-2",onContextMenu:p,onFocus:q},I.createElement("div",{className:"pointer-events-none absolute inset-0 flex items-center justify-center"},I.createElement(pF,{size:40})),I.createElement("div",{className:"w-full h-full relative",ref:y}),',
        'I.createElement("div",{"data-testid":"terminal-active",className:"w-full h-full relative flex flex-col min-h-0",onContextMenu:p,onFocus:q},I.createElement("div",{"data-agy-term-stage":"1",className:"flex-1 min-h-0 w-full relative flex flex-col px-3 py-2 overflow-hidden"},I.createElement("div",{className:"pointer-events-none absolute inset-0 flex items-center justify-center"},I.createElement(pF,{size:40})),I.createElement("div",{"data-agy-term-xterm":"1",className:"flex-1 min-h-0 w-full relative",ref:y})),I.createElement("div",{"data-agy-term-extrakeys":b.terminalId,className:"shrink-0 w-full"}),',
        "LCe_extrakeys_mount_point",
    )
    # 3b. Fix terminal listKey / workspaceUri mismatch so newly created terminals always show up in AuxPane
    content = must_replace(
        content,
        'function Cob(a,b,c){if(c===void 0)return fE(a,b);var d=[],f=[];for(let g of a.processesById.values())g.listKey===c?d.push(g.proc):g.listKey===b&&f.push(g.proc);return d.length===0?f:f.length===0?d:[...d,...f]}',
        'function Cob(a,b,c){var d=[],f=[];for(let g of a.processesById.values()){var h=g.proc.conversationId?gE(g.proc.conversationId):void 0;c!==void 0&&g.listKey===c?d.push(g.proc):(g.listKey===b||h&&h===b)&&f.push(g.proc)}return d.length===0?f:f.length===0?d:[...d,...f]}',
        "Cob_match_by_conversation_id",
    )
    content = must_replace(
        content,
        'let l=this.backend,m=a.conversationId??"",n=a.splitFromTerminalId?"split":"new",p=`${n}:${m}`;',
        'let l=this.backend,_reqWs=a.workspaceUri,m=a.conversationId??"",n=a.splitFromTerminalId?"split":"new",p=`${n}:${m}`;',
        "Yob_createTerminal_capture_reqWs",
    )
    content = must_replace(
        content,
        'var h=g.workspaceUri?Hg(g.workspaceUri):gE(g.conversationId??f??"");var k=new Set([h]);t&&t.listKey!==h&&k.add(t.listKey);this.register(g,h);t?.proc.dispose();Job(this,k)',
        'var _wk=_reqWs||g.workspaceUri,h=_wk?Hg(_wk):gE(g.conversationId??f??"");var k=new Set([h]);(g.conversationId||f)&&k.add(gE(g.conversationId??f));g.workspaceUri&&Hg(g.workspaceUri)!==h&&k.add(Hg(g.workspaceUri));t&&t.listKey!==h&&k.add(t.listKey);this.register(g,h);t?.proc.dispose();Job(this,k)',
        "Yob_createTerminal_listKey_and_notify",
    )
    content = must_replace(
        content,
        'Kob(a,b);c&&a.listsChanged.fire(new Set([c.listKey]));a.terminalRemovedEvents.fire(b)',
        'Kob(a,b);c&&a.listsChanged.fire(new Set(c.proc.conversationId?[c.listKey,gE(c.proc.conversationId)]:[c.listKey]));a.terminalRemovedEvents.fire(b)',
        "Vob_notify_conversation_on_exit",
    )
    return content


def apply_seasonal_touches_patch(content):
    content = must_replace(
        content,
        'holidayFrost:g9({enabled:!1})',
        'holidayFrost:g9({enabled:!0})',
        "holidayFrost_mobile_enabled",
    )
    content = must_replace(
        content,
        'holidayFrost:{feature:{enabled:!1,ignoreDate:!1},applyAll:[{runtimeGating:{host:[ej.Web.Desktop,ej.Electron],customFlag:"enable-holiday-frost"},\nfeature:{enabled:!0}},{runtimeGating:{host:[ej.Web.Desktop,ej.Electron],customFlag:"enable-holiday-frost-ignore-date"},feature:{ignoreDate:!0}}]}',
        'holidayFrost:{feature:{enabled:!0,ignoreDate:!1}}',
        "holidayFrost_feature_enabled",
    )
    return content


def apply_android_native_voice_aec_patch(content):
    # 1. Route speaker level probe iA() to native playback envelope when active
    content = must_replace(
        content,
        'function iA(){if(!gA||!hA)return 0;',
        'function iA(){if(typeof window!=="undefined"&&typeof window.__agNativeSpkLvl==="function")return window.__agNativeSpkLvl();if(!gA||!hA)return 0;',
        "iA_native_speaker_level",
    )
    # 2. Route Ubb() 24kHz TTS playback through Android AudioTrack (USAGE_VOICE_COMMUNICATION) with automatic WebAudio fallback
    native_ubb = (
        'function Ubb(a=1){'
        'if(typeof window!=="undefined"&&window.Android&&typeof window.Android.voiceStartPlayback==="function"){'
        'var __agNativeVoiceV1=!1;'
        'try{__agNativeVoiceV1=!!window.Android.voiceStartPlayback(a)}catch(_nve){__agNativeVoiceV1=!1}'
        'if(__agNativeVoiceV1){'
        'var _ng=!1,_nk=0,_nvol=a,_nlvl=0,_nle=0,'
        '_nnow=()=>typeof performance!=="undefined"&&typeof performance.now==="function"?performance.now()/1E3:Date.now()/1E3,'
        '_nspk=()=>!_ng&&_nnow()<_nle?_nlvl:0;'
        'window.__agNativeSpkLvl=_nspk;'
        'return{'
        'warmup:()=>{},'
        'enqueuePcm24k:p=>{if(_ng||!p||p.byteLength<2)return;'
        'try{'
        'var _t=new Int16Array(p,0,Math.floor(p.byteLength/2)),_sum=0;'
        'for(var _i=0;_i<_t.length;_i++){var _x=_t[_i]/32768;_sum+=_x*_x}'
        'var _rms=_t.length?Math.min(1,Math.sqrt(_sum/_t.length)*5):0,'
        '_u=new Uint8Array(p,0,_t.length*2),_bs="",_ci=0;'
        'for(;_ci<_u.length;_ci+=8192)_bs+=String.fromCharCode.apply(null,_u.subarray(_ci,Math.min(_ci+8192,_u.length)));'
        'window.Android.voiceEnqueuePcm24k&&window.Android.voiceEnqueuePcm24k(btoa(_bs));'
        'var _cur=_nnow(),_st=Math.max(_cur,_nk),_en=_st+_t.length/24E3;'
        '_nk=_en;_nlvl=_rms;_nle=_en;Ebb("speaker");'
        'return{startAt:_st,endAt:_en}'
        '}catch(_ne){return}'
        '},'
        'clearWithRamp:()=>{_nk=_nnow()+.02;_nlvl=0;_nle=0;try{window.Android.voiceClearPlayback&&window.Android.voiceClearPlayback()}catch(_ce){}},'
        'getTiming:()=>({currentTime:_nnow(),scheduledEnd:_nk}),'
        'setVolume:p=>{_nvol=p;try{window.Android.voiceSetVolume&&window.Android.voiceSetVolume(p)}catch(_ve){}},'
        'close:()=>{if(_ng)return;_ng=!0;_nk=0;_nlvl=0;_nle=0;if(window.__agNativeSpkLvl===_nspk)window.__agNativeSpkLvl=null;try{window.Android.voiceStopPlayback&&window.Android.voiceStopPlayback()}catch(_se){}}'
        '}}}'
        'var b=null,c=null,d=null,f=null,g=!1,h=a,k=0,l=null,m=new Set,n=()=>{if(!b||!c){'
    )
    content = must_replace(
        content,
        'function Ubb(a=1){var b=null,c=null,d=null,f=null,g=!1,h=a,k=0,l=null,m=new Set,n=()=>{if(!b||!c){',
        native_ubb,
        "Ubb_native_voice_playback",
    )
    # 3. Opt only Live Voice calls into native AEC capture (dictation/voice memo callers stay untouched)
    content = must_replace(
        content,
        'pa.call(ia,ea))},{deviceId:f,autoGainControl:!1,signal:U.signal,timeoutMs:ba()?9E4:3E4})',
        'pa.call(ia,ea))},{deviceId:f,autoGainControl:!1,nativeVoiceAec:!0,signal:U.signal,timeoutMs:ba()?9E4:3E4})',
        "live_voice_Tbb_native_opt_in",
    )
    # 4. Route Tbb() capture through Android AudioRecord (VOICE_COMMUNICATION + hardware AEC/NS) when opted in
    native_tbb = (
        'async function Tbb(a,b){var c=e,d=e;try{'
        'let f=typeof b==="string"||b===void 0?{deviceId:b,autoGainControl:!1}:b;'
        'if(f&&f.nativeVoiceAec&&!f.signal?.aborted&&typeof window!=="undefined"&&window.Android&&typeof window.Android.voiceStartCapture==="function"){'
        'var _nCapOk=!1;try{_nCapOk=!!window.Android.voiceStartCapture()}catch(_nce){_nCapOk=!1}'
        'if(_nCapOk){'
        'var _na=!1,_nh,_nst=()=>{if(_na)return;_na=!0;fA=0;if(window.__agOnNativeMicPcm===_nh)window.__agOnNativeMicPcm=null;try{f.signal?.removeEventListener?.("abort",_nst)}catch(_re){}try{window.Android.voiceStopCapture&&window.Android.voiceStopCapture()}catch(_se){}};'
        '_nh=_b64=>{if(_na)return;try{var _bin=atob(_b64),_ln=_bin.length,_u8=new Uint8Array(_ln);for(var _i=0;_i<_ln;_i++)_u8[_i]=_bin.charCodeAt(_i);var _ab=_u8.buffer,_i16=new Int16Array(_ab);if(_i16.length){var _sm=0;for(var _j=0;_j<_i16.length;_j++){var _sv=_i16[_j]/32768;_sm+=_sv*_sv}fA=Math.min(1,Math.sqrt(_sm/_i16.length)*5)}else fA=0;fA>=.04&&Ebb("mic");a(_ab)}catch(_me){}};'
        'window.__agOnNativeMicPcm=_nh;try{f.signal?.addEventListener?.("abort",_nst,{once:!0})}catch(_ae){}fA=0;if(f.signal?.aborted)_nst();'
        'return{get ctx(){return null},get stream(){return null},get captureMode(){return"android_native_aec"},sampleRate:16E3,setDevice:()=>Promise.resolve(),reconnect:()=>Promise.resolve(),stop:()=>{_nst();return Promise.resolve()}}'
        '}}'
        'let '
    )
    content = must_replace(
        content,
        'async function Tbb(a,b){var c=e,d=e;try{let f=typeof b==="string"||b===void 0?{deviceId:b,autoGainControl:!1}:b,',
        native_tbb,
        "Tbb_native_voice_capture",
    )
    # 5. Ensure Live Voice teardown always ends Android communication mode & releases callbacks
    content = must_replace(
        content,
        'MA&&(MA.close(),MA=null);xcb.clearAllDirectConversations();',
        'MA&&(MA.close(),MA=null);try{typeof window!=="undefined"&&(window.__agNativeSpkLvl=null,window.__agOnNativeMicPcm=null,window.Android&&window.Android.voiceEndSession&&window.Android.voiceEndSession())}catch(_ve){}xcb.clearAllDirectConversations();',
        "xA_native_voice_teardown",
    )
    return content


def apply_custom_plugins_skills_patch(content):
    if "__agCustomPluginsSkillsV1" in content:
        return content
    # 1. Enable official custom marketplaces flag in jc
    old_jc_v1 = (
        'jc=["enable-voice-relay","enable-voice-remote","enable-permissions-selector",'
        '"enable-paste-text-as-snippet","jetski-autonomous-mode",'
        '"enable-orchestrator-model-selection","enable-i18n",'
        '"remote-control-setting-enabled","enable-remote-conversation-terminal",'
        '...(G6()?["enable-developer-mode"]:[])'
    )
    new_jc_v1 = (
        'jc=["enable-voice-relay","enable-voice-remote","enable-permissions-selector",'
        '"enable-paste-text-as-snippet","jetski-autonomous-mode",'
        '"enable-orchestrator-model-selection","enable-i18n",'
        '"remote-control-setting-enabled","enable-remote-conversation-terminal",'
        '"enable-add-marketplace",'
        '...(G6()?["enable-developer-mode"]:[])'
    )
    content = must_replace(content, old_jc_v1, new_jc_v1, "jc_enable_add_marketplace")

    # 2. Unlock + Add header menu & Add Marketplace selector on Android & Desktop
    content = must_replace(
        content,
        "showHeaderAddMenu:!1,enablePluginThemes:!1,enableAddMarketplace:!1",
        "showHeaderAddMenu:!0,enablePluginThemes:!1,enableAddMarketplace:!0",
        "customizations_enable_add_menu_and_marketplace",
    )

    # 3. Extend Kle (+ Add menu) with Android local plugin (.zip) & skill (.zip / SKILL.md) importers
    content = must_replace(
        content,
        'function Kle({createDisabledReason:a,onAddSkill:b,isSkillUploadBusy:c=!1}){var d=(0,I.useContext)(dA),f=Ll(Gl),g=(0,I.useRef)(null),[h,k]=(0,I.useState)(!1),[l,m]=(0,I.useState)(!1),n=xke(),p=n.canCreatePlugin,q=n.canAddSkill,r=n.canAddLocalMcp;n=n.canAddUserMcp;d=d?.userPlugins;var t=r||n;f=d?`${JC(d)}:${f?.state==="signedIn"?f.context.authSuccessCount??0:"signedOut"}`:"";var [u,v]=(0,I.useState)(f);u!==f&&(v(f),m(!1));l&&!n&&m(!1);h&&!r&&k(!1);var x=oje(a,"header_menu"),y=AL(),A=(0,I.useCallback)((E,',
        'function Kle({createDisabledReason:a,onAddSkill:b,isSkillUploadBusy:c=!1}){var d=(0,I.useContext)(dA),f=Ll(Gl),g=(0,I.useRef)(null),[h,k]=(0,I.useState)(!1),[l,m]=(0,I.useState)(!1),n=xke(),p=n.canCreatePlugin,q=n.canAddSkill,r=n.canAddLocalMcp;n=n.canAddUserMcp;d=d?.userPlugins;var _agImp=typeof window!=="undefined"&&!!(window.Android&&typeof window.Android.importCustomPlugin==="function"&&typeof window.Android.importCustomSkill==="function"),_agStore=z_(),[_agToast,_agSetToast]=(0,I.useState)(null);(0,I.useEffect)(()=>{if(!_agImp)return;var _ti=0,_fn=res=>{if(!res)return;res.ok&&(_agStore?.refresh?.(),_agStore?.refreshSkills?.());_agSetToast({ok:!!res.ok,message:String(res.message||(res.ok?"Imported successfully":"Import failed"))});_ti&&clearTimeout(_ti);_ti=setTimeout(()=>{_agSetToast(null)},5000)};window.__agOnCustomImportResult=_fn;window.__agCustomPluginsSkillsV1=!0;return()=>{_ti&&clearTimeout(_ti);if(window.__agOnCustomImportResult===_fn)delete window.__agOnCustomImportResult}},[_agImp,_agStore]);var t=r||n;f=d?`${JC(d)}:${f?.state==="signedIn"?f.context.authSuccessCount??0:"signedOut"}`:"";var [u,v]=(0,I.useState)(f);u!==f&&(v(f),m(!1));l&&!n&&m(!1);h&&!r&&k(!1);var x=oje(a,"header_menu"),y=AL(),A=(0,I.useCallback)((E,',
        "Kle_custom_import_state_and_hook",
    )
    content = must_replace(
        content,
        'return p||q||t?I.createElement(I.Fragment,null,I.createElement(PM,{onOpenChange:E=>{E&&A(ah.CUSTOMIZATIONS_ADD_MENU_OPEN,"customizations_add_menu_button")}},',
        'return p||q||t||_agImp?I.createElement(I.Fragment,null,I.createElement(PM,{onOpenChange:E=>{E&&A(ah.CUSTOMIZATIONS_ADD_MENU_OPEN,"customizations_add_menu_button")}},',
        "Kle_always_show_when_android_import_available",
    )
    content = must_replace(
        content,
        'onClick:()=>{x(g.current)}},z))),h&&r&&I.createElement(Jle,{finalFocus:f,onClose:()=>{k(!1)}}),l&&n&&d&&I.createElement(Rke,{finalFocus:f,service:d,onAdded:()=>{m(!1)},onClose:()=>{m(!1)}})):null};',
        'onClick:()=>{x(g.current)}},z),_agImp&&(p||q||t)&&I.createElement(WM,null),_agImp&&I.createElement(SM,{icon:I.createElement(cy,{name:"inventory_2",size:16}),"data-testid":"customizations-import-local-plugin",onClick:()=>{window.Android.importCustomPlugin()}},"Import plugin (.zip)"),_agImp&&I.createElement(SM,{icon:I.createElement(cy,{name:"upload",size:16}),"data-testid":"customizations-import-local-skill",onClick:()=>{window.Android.importCustomSkill()}},"Import skill (.zip / SKILL.md)"))),_agToast&&I.createElement("div",{"data-testid":"agy-custom-import-toast",role:"status",className:sj("fixed bottom-5 left-1/2 -translate-x-1/2 z-[10000] max-w-[calc(100vw-32px)] rounded-xl border px-3.5 py-2 text-xs font-medium shadow-lg",_agToast.ok?"bg-popover text-popover-foreground border-border":"bg-error/15 text-error border-error/30")},_agToast.message),h&&r&&I.createElement(Jle,{finalFocus:f,onClose:()=>{k(!1)}}),l&&n&&d&&I.createElement(Rke,{finalFocus:f,service:d,onAdded:()=>{m(!1)},onClose:()=>{m(!1)}})):null};',
        "Kle_local_import_menu_items_and_toast",
    )
    return content


def patch_upstream_main(file_path):
    if not os.path.isfile(file_path):
        print(f"[web-patch-2.43.8] file not found: {file_path}", file=sys.stderr)
        return False

    with open(file_path, "r", encoding="utf-8") as f:
        content = f.read()

    _base_patched = (
        "_agDU=" in content
        and "_agNoCqh=" in content
        and "Android.getTheme" in content
        and "__AgRootEB" in content
        and "agy-application-settings-anchor" in content
        and "I.createElement(Iqe,null),r!==void 0" in content
        and 'userAgent.toLowerCase().includes("android")?!1:pt()' in content
        and 'case "Automations":return I.createElement(vLe,null);' in content
        and "agy-lexical-composer" in content
        and 'geminiApiKeys:{feature:{enabled:!0}' in content
        and "window.Android.relaunchApp" in content
        and "window.Android.openUrl" in content
        and "if(b?.error){g(!1);return}" in content
        and 'document.visibilityState==="hidden"||!document.hasFocus()' in content
        and "_agVis" in content
        and "_agHasEditableFocus" in content
        and "visibility 0s 300ms" in content
        and 'l?.cloud?(!m||m==="outside-of-project"||f||d.has(m)||c.has(m)||k)' in content
        and 'i18n:{feature:{enabled:!0}}' in content
        and 'remoteControl:{feature:{available:!0,sessionVisibilityEnabled:!0}}' in content
        and 'agy-remote-host-mode-anchor' in content
        and 'data-agy-term-extrakeys' in content
        and 'data-agy-term-stage' in content
        and 'holidayFrost:{feature:{enabled:!0,ignoreDate:!1}}' in content
        and '__agSidebarDefaultInit' in content
        and '__agResponsiveBreakpointInit' in content
        and '_reqWs=a.workspaceUri' in content
        and 'modal:!1,value:a,defaultValue:b' in content
        and 'positionMethod:"fixed",sideOffset:d,alignItemWithTrigger:g' in content
    )
    if (
        _base_patched
        and "__agMpSmartV4" in content
        and "__agNativeVoiceV1" in content
        and "__agCustomPluginsSkillsV1" in content
    ):
        print("[web-patch-2.43.8] main.js already patched (v2.43.8 / Smart Marketplace V4 + Native Voice AEC V1 + Custom Plugins/Skills V1 + upstream 2.43.1 + 31-lang i18n + Official Remote Control + Terminal Extra-Keys)")
        return True
    if _base_patched and "__agMpSmartV4" in content and "__agNativeVoiceV1" in content:
        content = apply_custom_plugins_skills_patch(content)
        with open(file_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(content)
        print("[web-patch-2.43.8] Applied Custom Plugins & Skills V1 patch to main.js!")
        return True
    if _base_patched and "__agMpSmartV4" in content:
        content = apply_android_native_voice_aec_patch(content)
        content = apply_custom_plugins_skills_patch(content)
        with open(file_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(content)
        print("[web-patch-2.43.8] Applied Native Voice AEC V1 + Custom Plugins & Skills V1 patch to main.js!")
        return True
    if _base_patched and "__agMpSmartV3" in content:
        content = must_replace(content, OLD_MP_BLOCK_V3, NEW_MP_BLOCK_V4, "upgrade_marketplace_v3_to_v4")
        content = apply_android_native_voice_aec_patch(content)
        content = apply_custom_plugins_skills_patch(content)
        with open(file_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(content)
        print("[web-patch-2.43.8] Upgraded main.js Marketplace bridge V3 -> V4 + Native Voice AEC V1 + Custom Plugins & Skills V1!")
        return True

    # 0. Top-level viewport & container query unit helpers
    content = must_replace(
        content,
        "(function(){'use strict';var xa;",
        '(function(){\'use strict\';var _agDU=typeof CSS!=="undefined"&&typeof CSS.supports==="function"&&CSS.supports("height","100dvh")?"dvh":"vh",_agNoCqh=typeof window!=="undefined"&&typeof window.__AG_SDK_INT__==="number"&&window.__AG_SDK_INT__>0&&window.__AG_SDK_INT__<=30||typeof CSS==="undefined"||typeof CSS.supports!=="function"||!CSS.supports("height","100cqh"),_agCU=_agNoCqh?`1${_agDU}`.slice(1):"cqh",_agHasSup=typeof CSS!=="undefined"&&typeof CSS.supports==="function"&&CSS.supports("selector(:has(*))"),xa;',
        "top_level_agDU_viewport_unit",
    )

    # 1a. oad() system theme resolver via window.Android.getTheme()
    content = must_replace(
        content,
        'function oad(){return typeof window!=="undefined"&&window.matchMedia?window.matchMedia("(prefers-color-scheme: dark)").matches:!1}',
        'function oad(){try{if(typeof window!=="undefined"&&window.Android&&typeof window.Android.getTheme==="function"){var _t=window.Android.getTheme();if(_t==="dark")return!0;if(_t==="light")return!1}if(typeof window!=="undefined"&&window.__AG_RESOLVED_THEME__){if(window.__AG_RESOLVED_THEME__==="dark")return!0;if(window.__AG_RESOLVED_THEME__==="light")return!1}}catch(_e){}return typeof window!=="undefined"&&window.matchMedia?window.matchMedia("(prefers-color-scheme: dark)").matches:!1}',
        "oad_system_theme",
    )

    # 1b. $6e(a) hostTheme=system resolver + unconditional startup call
    content = must_replace(
        content,
        'function $6e(a){if(typeof window!=="undefined"){var b=(new URLSearchParams(window.location.search)).get("hostTheme");b!=="dark"&&b!=="light"||Mi.setState(b);',
        'function $6e(a){if(typeof window!=="undefined"){var b=(new URLSearchParams(window.location.search)).get("hostTheme");b==="system"&&(b=typeof window!=="undefined"&&window.Android&&window.Android.getTheme?window.Android.getTheme():(typeof window!=="undefined"?window.__AG_RESOLVED_THEME__:void 0));b!=="dark"&&b!=="light"||Mi.setState(b);',
        "$6e_hostTheme",
    )
    content = must_replace(content, "f&&$6e(g?.router);", "$6e(g?.router);", "$6e_startup_call")

    # 1c. Theme sync
    content = must_replace(
        content,
        'B=G=>{m.setState(G);G=q_({hostTheme:b?Mi.getState():void 0,themeMode:G});var H=v.getState();H=G===2?H.light:H.dark;var M=r_(G);D=!0;try{B$c(M,H,G,b)}finally{D=!1}l.setState(M);z(M)}',
        'B=G=>{m.setState(G);var _origG=G;G=q_({hostTheme:b?Mi.getState():void 0,themeMode:G});var H=v.getState();H=G===2?H.light:H.dark;var M=r_(G);D=!0;try{B$c(M,H,G,b)}finally{D=!1}l.setState(M);try{var _m=M.uiTheme==="vs-dark"?"dark":"light",_thm=b||_origG!==1?_m:"system";window.__agSelectedTheme=_thm;window.Android&&window.Android.setTheme&&window.Android.setTheme(_thm)}catch(_e){}z(M)}',
        "theme_setTheme",
    )
    content = must_replace(
        content,
        ':window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change",\n()=>{m.getState()===1&&B(1)});',
        ':(c=()=>{if(c._updating)return;c._updating=!0;try{var _cur=window.Android&&window.Android.getTheme?window.Android.getTheme():window.__AG_RESOLVED_THEME__;if((_cur==="dark"||_cur==="light")&&Mi.getState()!==_cur)Mi.setState(_cur)}catch(_e){}try{m.getState()===1&&B(1)}catch(_e){}try{typeof window!=="undefined"&&window.dispatchEvent(typeof CustomEvent==="function"?new CustomEvent("__ag_theme_change"):new Event("__ag_theme_change"))}catch(_e){}c._updating=!1},c._updating=!1,window.__agOnSystemThemeChanged=c,Mi.onDidChange(()=>{c._updating||c()}),window.matchMedia&&window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change",c));',
        "theme_system_listener",
    )
    content = must_replace(
        content,
        "pushUpdate:G=>{switch(G){case 2:G=2;break;case 3:G=1;break;case 1:G=3;break;default:G=1}P6e(a,G)}",
        'pushUpdate:G=>{var _orig=G;switch(G){case 2:G=2;break;case 3:G=1;break;case 1:G=3;break;default:G=1}P6e(a,G);B(_orig);try{var _um=_orig===2?"light":(_orig===3?"dark":"system");window.Android&&window.Android.setThemeByUser&&window.Android.setThemeByUser(_um)}catch(_e){}}',
        "theme_pushUpdate",
    )

    # 2. AuxPane v2 redesign + Overview button (Iqe) on Mobile & Desktop + Local Iframe Preview (aFc)
    content = must_replace(
        content,
        'auxPaneComponent:{feature:{overviewPanelMode:"outputs"}}',
        'auxPaneComponent:{feature:{overviewPanelMode:"full",redesignEnabled:!0}}',
        "auxPane_outputs_to_full",
    )
    content = must_replace(content, 'I.createElement(Vre,{cascadeId:a}),r!==void 0&&(r.kind!=="customView"||t.length>0)&&I.createElement(HZ,{iconName:"dock_to_bottom",onClick:()=>{z()},"aria-label":H,dataTestId:"mobile-toggle-aux-sidebar",size:"icon-touch",showAttentionDot:q})', 'I.createElement(Vre,{cascadeId:a}),I.createElement(Iqe,null),r!==void 0&&(r.kind!=="customView"||t.length>0)&&I.createElement(HZ,{iconName:"dock_to_bottom",onClick:()=>{z()},"aria-label":H,dataTestId:"mobile-toggle-aux-sidebar",size:"icon-touch",showAttentionDot:q})', "mobile_header_Iqe")
    content = must_replace(content, 'u=q?I.createElement(dIe,{content:V,sidePanel:Y}):I.createElement(XIe,', 'u=q?I.createElement(dIe,{content:F,sidePanel:Y}):I.createElement(XIe,', "mobile_dIe_with_overview_host")
    content = must_replace(content, 'return I.createElement(gHe,\n{cascadeId:m,presentation:B,enabled:!q&&(n||p)},', 'return I.createElement(gHe,\n{cascadeId:m,presentation:B,enabled:n||p},', "mobile_gHe_overview_detection")
    content = must_replace(content, 'function dne(a,b){a=b??a;', 'function dne(a,b){a=a??b;', "dne_keep_open_when_count_positive")
    content = must_replace(
        content,
        '{id:"modifiedFiles",get title(){return S3("modifiedFiles")},defaultEnabled:!1}',
        '{id:"modifiedFiles",get title(){return S3("modifiedFiles")},defaultEnabled:!0}',
        "enable_modifiedFiles_by_default",
    )
    content = must_replace(content, '{type:"fileView",id:"open-file",get title(){return chrome.i18n.getMessage("8000827999079388906")},\nicon:I.createElement(cy,{name:"draft",size:16}),veKey:"v31",onSelect:({logEvent:a,commandsService:b,openSidePanelTab:c,panelScope:d,getOpenFileNewTabAction:f})=>{a("aux_new_tab_open_file_click");f()==="emptyFileTab"?c({type:"fileView",fileView:{}},void 0,{panelScope:d,keepOpen:!0,source:"new_tab_card"}):b?.executeCommand("openCommandPalette")}}', '{type:"fileView",id:"open-file",get title(){return chrome.i18n.getMessage("8000827999079388906")},\nicon:I.createElement(cy,{name:"draft",size:16}),veKey:"v31",onSelect:({logEvent:a,openSidePanelTab:c,panelScope:d})=>{a("aux_new_tab_open_file_click");c({type:"fileView",fileView:{}},void 0,{panelScope:d,keepOpen:!0,source:"new_tab_card"})}}', "open_file_card")
    content = must_replace(content, 'fileExplorerTab:{feature:{isEnabled:!1},', 'fileExplorerTab:{feature:{isEnabled:!0},', "fileExplorerTab_main")
    content = must_replace(
        content,
        'browserAuxPane:{feature:!1,\napplyAll:[{runtimeGating:{host:[ej.Web.Desktop,ej.Web.Mobile],userCohort:["google"]},feature:aFc},',
        'browserAuxPane:{feature:!1,\napplyAll:[{runtimeGating:{host:[ej.Web.Desktop,ej.Web.Mobile]},feature:aFc},',
        "browserAuxPane_iframe_preview_remote",
    )
    content = must_replace(
        content,
        'browserAuxPane:{feature:!1,applyAll:[{runtimeGating:{host:[ej.Web.Desktop,ej.Web.Mobile],userCohort:["google"]},feature:aFc},',
        'browserAuxPane:{feature:!1,applyAll:[{runtimeGating:{host:[ej.Web.Desktop,ej.Web.Mobile]},feature:aFc},',
        "browserAuxPane_iframe_preview_main",
    )

    # 3. Plugins/Marketplace V3 + Automations
    content = must_replace(
        content,
        'plugins:{feature:!1,applyAll:[{runtimeGating:{customFlag:"enable-plugins"},feature:!0}]}',
        'plugins:{feature:!0,applyAll:[{runtimeGating:{customFlag:"enable-plugins"},feature:!0}]}',
        "plugins_feature",
    )
    content = must_replace(
        content,
        'y=Gi(b.getExperimentEnabledProvider("enable-sidecars"),D=>l&&(m||D));',
        'y=Ji(!0);',
        "extensibility_y",
    )
    content = must_replace(
        content,
        'showUISidecars:b.getExperimentEnabledProvider("enable-ui-sidecars"),showDeclaredPermissions:b.getExperimentEnabledProvider("jetski-sidecar-declared-permissions"),',
        'showUISidecars:Ji(!0),showDeclaredPermissions:b.getExperimentEnabledProvider("jetski-sidecar-declared-permissions"),',
        "extensibility_flags",
    )
    content = must_replace(content, 'deletePlugin:async z=>n(async B=>{var D=Bc(lia);D.pluginId=z.pluginId;return B.deletePlugin(D)}),listPluginAuthProviders:async z=>\nn(B=>B.listPluginAuthProviders(Bc(mia,z??{}))),', 'deletePlugin:async z=>{try{var _dr=await n(async B=>{var D=Bc(lia);D.pluginId=z.pluginId;return B.deletePlugin(D)});if(_dr&&_dr.success!==!1)return _dr}catch(_e){}try{if(window.Android&&window.Android.uninstallMarketplacePlugin&&window.Android.uninstallMarketplacePlugin(z.pluginId)){await new Promise(r=>setTimeout(r,250));return{success:!0,message:""}}}catch(_e2){}return{success:!1,message:"Failed to delete plugin"}},listPluginAuthProviders:async z=>{try{return await n(B=>B.listPluginAuthProviders(Bc(mia,z??{})))}catch(_e){return{providers:[]}}},', "deletePlugin_and_authProviders_fallback")
    content = must_replace(content, 'searchMarketplace:async z=>n(B=>B.searchMarketplace(Bc(yia,{query:z.query??"",groupId:z.groupId??"",pageToken:z.pageToken??"",marketplace:z.marketplace??""}))),listCustomMarketplaces:async()=>n(z=>z.listCustomMarketplaces(Bc(Aia,{}))),addCustomMarketplace:async z=>n(B=>B.addCustomMarketplace(Bc(Bia,{source:z.source,gitRef:z.gitRef??"",sparsePaths:z.sparsePaths??[],autoSync:z.autoSync??!1,validateOnly:z.validateOnly??!1}))),syncCustomMarketplace:async z=>n(B=>B.syncCustomMarketplace(Bc(Cia,{name:z.name}))),\nremoveCustomMarketplace:async z=>n(B=>B.removeCustomMarketplace(Bc(Dia,{name:z.name}))),getMarketplaceCustomization:async z=>n(B=>B.getMarketplaceCustomization(Bc(Jia,{id:z.id,includePreview:z.includePreview??!1}))),getMarketplaceBundles:async z=>n(B=>B.getMarketplaceBundles(Bc(xia,{ids:z.ids??[]}))),getMarketplaceFeatured:async()=>n(z=>z.getMarketplaceFeatured(Bc(zia,{}))),getOnboardingPersonas:async()=>n(z=>z.getOnboardingPersonas(Bc(Eia,{}))),detectExternalAgentMigrations:async()=>n(z=>z.detectExternalAgentMigrations(Bc(Fia,\n{}))),importExternalAgentMigrations:async z=>n(B=>B.importExternalAgentMigrations(Bc(Gia,{selectedItemIds:z.selectedItemIds,selectedSessionIds:z.selectedSessionIds}))),getMarketplacePluginUpdates:async z=>n(B=>B.getMarketplacePluginUpdates(Bc(Hia,{}),z?.signal?{signal:z.signal}:void 0)),dismissMarketplacePluginUpdates:async z=>n(B=>B.dismissMarketplacePluginUpdates(Bc(Iia,{ids:z?.ids??[]}))),installCustomization:async z=>n(B=>B.installCustomization(Bc(Kia,{id:z.id,bundleId:z.bundleId,isUpgrade:z.isUpgrade,\nexcludedMemberIds:z.excludedMemberIds??[]}))),', NEW_MP_BLOCK_V4, "marketplace_rpcs_v4")
    content = must_replace(
        content,
        'function XX(a,b){return b.find(c=>IUc(c.installedFrom,a))}',
        'function XX(a,b){return b.find(c=>IUc(c.installedFrom,a)||(a?.id&&VX(c)===a.id.split("/").pop()))}',
        "XX_match_by_dir_fallback",
    )
    content = must_replace(
        content,
        '["App",{sections:[{get title(){return chrome.i18n.getMessage("5555152928001011405")},\nsettings:[ij.KEEP_COMPUTER_AWAKE,ij.RUN_IN_BACKGROUND,ij.AUTO_CHECK_FOR_UPDATES]}]}]]);',
        '["App",{sections:[{get title(){return chrome.i18n.getMessage("5555152928001011405")},\nsettings:[ij.KEEP_COMPUTER_AWAKE,ij.RUN_IN_BACKGROUND,ij.AUTO_CHECK_FOR_UPDATES]}]}],["Automations",{sections:[]}]]);',
        "Hdc_automations_screen",
    )
    content = must_replace(
        content,
        '{screen:"Customizations",section:"agent"},\n{screen:"Environments",section:"system"}',
        '{screen:"Customizations",section:"agent"},{screen:"Automations",section:"agent"},\n{screen:"Environments",section:"system"}',
        "settings_nav_screens",
    )
    content = must_replace(
        content,
        'case "Customizations":return"extension";case "Environments":',
        'case "Customizations":return"extension";case "Automations":return"schedule";case "Environments":',
        "settings_nav_automations_icon",
    )
    content = must_replace(content, 'if(!a)return Hdc;var b=new Map(Hdc);b.delete("Customizations");return b', 'return Hdc', "Hdc_keep_customizations")
    content = must_replace(content, 'a.get("plugins")&&(n=n.filter(p=>p!=="Customizations"));return n', 'return n', "keep_customizations_in_settings")
    content = must_replace(content, 'var bYc=()=>{var {authorities:a,selectedAuthority:b,setSelectedAuthority:c,selectedGeminiDir:d,selectedConfigDir:f}=jY(),g=wk().get("projectsCustomizations")?.showHeadCustomizationsInMainScreen??!1,h=(0,I.useMemo)(()=>g?["file:///google/src/files/head/depot/"]:[],[g]);return a.length===0?(h=chrome.i18n.getMessage("5604820754051038624"),I.createElement(NW,{title:chrome.i18n.getMessage("559517386420690998")},I.createElement("div",{className:"flex items-center gap-2 text-muted-foreground"},I.createElement(pF,\n{size:14,className:"text-muted-foreground"}),h))):I.createElement(aYc,{key:b,geminiDir:d,configDir:f,workspaceUris:h,tabs:a.map(k=>({id:k.authority,label:k.displayName})),selectedAuthority:b,onSelectAuthority:c})}', 'var bYc=()=>I.createElement(w7c,null,I.createElement(ABe,null,I.createElement(Rie,null,I.createElement(sme,{embedded:!0}))))', "bYc_replace_with_marketplace_sme")
    content = must_replace(
        content,
        'case "Customizations":return I.createElement(bYc,null);',
        'case "Customizations":return I.createElement(bYc,null);case "Automations":return I.createElement(vLe,null);',
        "mobile_automations_screen",
    )
    content = must_replace(
        content,
        'c({to:"/",replace:h?.replace,search:k=>{k={...k};delete k.cascadeId;delete k.focused;',
        'c({to:"/",replace:h?.replace,search:k=>{k={...k};delete k.cascadeId;delete k.focused;delete k.settingsOpen;delete k.settingsScreen;delete k.settingsProjectId;delete k.settingsSection;delete k.settingsLocationId;',
        "close_settings_on_home_nav",
    )
    content = must_replace(content, 'function Mle({tab:a,onSelect:b,disabledReasons:c={}}){var d=I.useId(),f=chrome.i18n.getMessage("4017027107572436279");return I.createElement("nav",{"aria-label":f,className:"agy-pill inline-flex items-center h-8 rounded-lg border border-border bg-secondary/20 p-0.5 gap-0.5 select-none","data-testid":"plugins-tabs"},Lle.map(({tab:g,to:h})=>{a:{switch(g){case "browse":var k=chrome.i18n.getMessage("1190329632184314695");break a;case "installed":k=chrome.i18n.getMessage("6881474493510589049");break a}k=\nvoid 0}var l=g===a,m=c[g];return m!==void 0?(h=`${d}-${g}`,I.createElement(I.Fragment,{key:g},I.createElement("button",{type:"button","aria-disabled":"true","aria-label":`${k}, ${m}`,"data-tooltip-id":h,className:sj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary","text-secondary-foreground","opacity-50 !cursor-not-allowed"),"data-testid":`plugins-tab-${g}`},\nk),I.createElement(UI,{id:h,place:"bottom"},m))):I.createElement(x1,{key:g,to:h,activeOptions:{exact:!0},"aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:sj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary",l?"bg-secondary text-foreground":"text-secondary-foreground hover:text-foreground"),"data-testid":`plugins-tab-${g}`},k)}))}', 'function Mle({tab:a,onSelect:b,disabledReasons:c={},inRoute:inR=!0}){var d=I.useId(),f=chrome.i18n.getMessage("4017027107572436279");return I.createElement("nav",{"aria-label":f,className:"agy-pill inline-flex items-center h-8 rounded-lg border border-border bg-secondary/20 p-0.5 gap-0.5 select-none","data-testid":"plugins-tabs"},Lle.map(({tab:g,to:h})=>{var k=g==="browse"?chrome.i18n.getMessage("1190329632184314695"):g==="installed"?chrome.i18n.getMessage("6881474493510589049"):void 0,l=g===a,m=c[g];if(m!==void 0){h=`${d}-${g}`;return I.createElement(I.Fragment,{key:g},I.createElement("button",{type:"button","aria-disabled":"true","aria-label":`${k}, ${m}`,"data-tooltip-id":h,className:sj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary","text-secondary-foreground","opacity-50 !cursor-not-allowed"),"data-testid":`plugins-tab-${g}`},k),I.createElement(UI,{id:h,place:"bottom"},m))}var cls=sj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary",l?"bg-secondary text-foreground":"text-secondary-foreground hover:text-foreground");return inR?I.createElement(x1,{key:g,to:h,activeOptions:{exact:!0},"aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:cls,"data-testid":`plugins-tab-${g}`},k):I.createElement("button",{key:g,type:"button","aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:sj(cls,"border-none bg-transparent"),"data-testid":`plugins-tab-${g}`},k)}))}', "Mle_dual_mode")
    content = must_replace(content, 'function rme(a){var b=a.MarkdownRenderer,c=a.scroller,d=a.tabsHost;a=a.searchHost;var {q:f}=Jn({strict:!1}),g=xn({select:X=>X.location.pathname}),h=wk().get("customizations"),{marketplace:k,createDisabledReason:l}=cId(),{marketplaceDisabled:m}=nM(),n=h?.showPluginUpdates??!1,p=k.kind!=="open"||g.startsWith("/customizations/installed")?"installed":"browse";g=h?.pluginSources??"local";var q=z_(),r=g==="remote",[t,u]=(0,I.useState)(()=>f??q.searchQuery),[v,x]=(0,I.useState)(f);v!==f&&(x(f),f!==void 0&&\nu(f));(0,I.useEffect)(()=>{q.searchQuery=t},[q,t]);g=(h?.rankedMarketplace??!1)&&!r;var [y,A]=(0,I.useState)(()=>q.marketplaceCategory);(0,I.useEffect)(()=>{q.marketplaceCategory=y},[q,y]);var C=AE();C=nme({enabled:!!h?.enableAddMarketplace&&H3(h).showPlugins&&!m&&k.kind==="open"&&!r&&!Nj(h)&&!C});var [z,B]=(0,I.useState)(()=>q.marketplaceScope);(0,I.useEffect)(()=>{q.marketplaceScope=z},[q,z]);z&&z!=="default"&&C.available&&!C.isLoading&&!C.marketplaces.some(X=>X.name===z)&&B("");var D=(0,I.useCallback)(X=>\n{B(X);A(null);c.current&&(c.current.scrollTop=0)},[c]),E=C.available?z:"",F=z!==""&&!C.settled,G=Ile(E,C.marketplaces),H=E!==""&&E!=="default",M=C.marketplaces.length>0||!C.settled||C.error!==null,K=g&&!H?y?.id??"":"";h=h?.showHeaderAddMenu??!1;var L=yke({skills:ome,workspaceUris:pme,refetch:qme}),O=(0,I.useCallback)(X=>{A(X);c.current&&(c.current.scrollTop=0)},[c]);H=g&&p==="browse"&&!H;var P=chrome.i18n.getMessage("2076400007832484872"),Q=chrome.i18n.getMessage("2168145359142833715");P=I.createElement(vle,\n{searchQuery:t,onSearchQueryChange:u,placeholder:Q,inputTestId:"customizations-search",chips:H&&y?[{id:"category",label:y.label,removeLabel:P,onRemove:()=>{O(null)},testId:"marketplace-category-chip"}]:[],onInputClick:()=>{},onClearClick:()=>{}});var {logTabToggle:R,logSearch:S}=E1(),T=PHd(t,800),U=(0,I.useRef)(t),V=(0,I.useRef)("");(0,I.useEffect)(()=>{M&&(V.current=t)},[M,t]);(0,I.useEffect)(()=>{r||T===U.current||(U.current=T)&&!M&&T!==V.current&&S(p,T)},[T,p,r,M,S]);return I.createElement(mme,\n{searchQuery:r?"":t,category:K,onSelectCategory:g?O:void 0,rankedMarketplace:g,enabled:!m&&k.kind!=="hidden"&&!G&&!F,pending:!m&&F,marketplace:E},(!r&&n||k.kind!=="hidden")&&(0,Cn.createPortal)(I.createElement(I.Fragment,null,!r&&n&&I.createElement(gme,{enabled:!m}),C.available&&p==="browse"&&I.createElement(Gle,{customMarketplaces:C,scope:E,onScopeChange:D}),k.kind!=="hidden"&&I.createElement(Mle,{tab:p,onSelect:R,disabledReasons:k.kind==="disabled"?{browse:k.reason}:void 0})),d),(0,Cn.createPortal)(I.createElement("div",\n{className:"flex items-center gap-2"},I.createElement("div",{className:"min-w-0 flex-1"},P),H&&I.createElement(Nle,{category:y,onCategoryChange:O}),h&&I.createElement(Kle,{createDisabledReason:l,onAddSkill:L.startPick,isSkillUploadBusy:L.isBusy})),a),h&&L.error&&I.createElement("div",{className:"mb-4"},I.createElement(t1,{error:L.error,onDismiss:L.clearError})),I.createElement(WHd,{value:t},r?I.createElement(jme,{tab:p,MarkdownRenderer:b}):p==="browse"&&G?I.createElement(Hle,{marketplace:G}):I.createElement(An,\nnull)),h&&I.createElement(jke,{isOpen:!!L.pendingReplaceSkillId,skillId:L.pendingReplaceSkillId,onClose:L.cancelReplace,onConfirm:L.confirmReplace}))}\nfunction sme({MarkdownRenderer:a}={}){F3("v126");var b=xn({select:u=>Wl(u).customizationsLocationId}),{isScoped:c,requested:d,unavailable:f,pending:g}=$ie(b),h=gje(),k=!h&&c?d:void 0,l=chrome.i18n.getMessage("3243046395312326102"),m=chrome.i18n.getMessage("424943545922336388",[k?.label??""]),n=(0,I.useRef)(null);(0,I.useLayoutEffect)(()=>{n.current&&n.current.scrollTop!==0&&(n.current.scrollTop=0)},[b]);var [p,q]=(0,I.useState)(null),[r,t]=(0,I.useState)(null);return I.createElement("div",{className:"flex-1 flex flex-col overflow-hidden h-full min-h-0 bg-background"},\nI.createElement("div",{ref:n,className:"flex-1 overflow-y-auto min-h-0 [scrollbar-gutter:stable]"},I.createElement("div",{className:"sticky top-0 z-20 bg-background"},I.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-8 pb-4 flex flex-col gap-4"},I.createElement("div",{className:"flex flex-wrap items-center justify-between gap-2 sm:gap-4"},I.createElement("h1",{className:"text-xl font-medium text-foreground select-none sm:px-3 m-0"},k?m:l),I.createElement("div",{className:h?\n"flex flex-wrap items-center gap-2 sm:gap-3":"flex items-center gap-2.5"},I.createElement("div",{ref:q,className:"contents"}),h&&I.createElement(hje,{locationId:b}))),I.createElement("div",{ref:t,className:"contents"}))),I.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-2 pb-6"},f?I.createElement(ije,{location:d,locationId:b,pending:g}):p&&r&&I.createElement(wqb,{locationId:b},I.createElement(rme,{MarkdownRenderer:a,scroller:n,tabsHost:p,searchHost:r})))))};', 'function rme(a){var b=a.MarkdownRenderer||X1,c=a.scroller,d=a.tabsHost,emb=!!a.embedded;a=a.searchHost;var {q:f}=Jn({strict:!1}),g=xn({select:X=>X.location.pathname}),pMid=I.useContext(Jza),inR=!emb&&pMid!==void 0&&g.startsWith("/customizations"),[locTab,setLocTab]=(0,I.useState)("browse"),[det,setDet]=(0,I.useState)(null),h=wk().get("customizations"),{marketplace:k,createDisabledReason:l}=cId(),{marketplaceDisabled:m}=nM(),n=h?.showPluginUpdates??!1,p=k.kind!=="open"?"installed":inR?(g.startsWith("/customizations/installed")?"installed":"browse"):locTab;g=h?.pluginSources??"local";var q=z_(),r=g==="remote",[t,u]=(0,I.useState)(()=>f??q.searchQuery),[v,x]=(0,I.useState)(f);v!==f&&(x(f),f!==void 0&&u(f));(0,I.useEffect)(()=>{q.searchQuery=t},[q,t]);(0,I.useEffect)(()=>{if(!inR){window.__agCustSelect=setDet;window.__agCustTab=setLocTab;return()=>{if(window.__agCustSelect===setDet)window.__agCustSelect=null;if(window.__agCustTab===setLocTab)window.__agCustTab=null}}},[inR]);g=(h?.rankedMarketplace??!1)&&!r;var [y,A]=(0,I.useState)(()=>q.marketplaceCategory);(0,I.useEffect)(()=>{q.marketplaceCategory=y},[q,y]);var C=AE();C=nme({enabled:!!h?.enableAddMarketplace&&H3(h).showPlugins&&!m&&k.kind==="open"&&!r&&!Nj(h)&&!C});var [z,B]=(0,I.useState)(()=>q.marketplaceScope);(0,I.useEffect)(()=>{q.marketplaceScope=z},[q,z]);z&&z!=="default"&&C.available&&!C.isLoading&&!C.marketplaces.some(X=>X.name===z)&&B("");var D=(0,I.useCallback)(X=>\n{B(X);A(null);c.current&&(c.current.scrollTop=0)},[c]),E=C.available?z:"",F=z!==""&&!C.settled,G=Ile(E,C.marketplaces),H=E!==""&&E!=="default",M=C.marketplaces.length>0||!C.settled||C.error!==null,K=g&&!H?y?.id??"":"";h=h?.showHeaderAddMenu??!1;var L=yke({skills:ome,workspaceUris:pme,refetch:qme}),O=(0,I.useCallback)(X=>{A(X);c.current&&(c.current.scrollTop=0)},[c]);H=g&&p==="browse"&&!H;var P=chrome.i18n.getMessage("2076400007832484872"),Q=chrome.i18n.getMessage("2168145359142833715");P=I.createElement(vle,\n{searchQuery:t,onSearchQueryChange:u,placeholder:Q,inputTestId:"customizations-search",chips:H&&y?[{id:"category",label:y.label,removeLabel:P,onRemove:()=>{O(null)},testId:"marketplace-category-chip"}]:[],onInputClick:()=>{},onClearClick:()=>{}});var {logTabToggle:R,logSearch:S}=E1(),T=PHd(t,800),U=(0,I.useRef)(t),V=(0,I.useRef)("");(0,I.useEffect)(()=>{M&&(V.current=t)},[M,t]);(0,I.useEffect)(()=>{r||T===U.current||(U.current=T)&&!M&&T!==V.current&&S(p,T)},[T,p,r,M,S]);var onTab=tb=>{inR||setLocTab(tb);setDet(null);R(tb)};if(!inR&&det)return I.createElement("div",null,I.createElement("button",{type:"button",onClick:()=>setDet(null),className:"mb-4 inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground bg-transparent border-none cursor-pointer p-0"},I.createElement(cy,{name:"arrow_back",size:16}),chrome.i18n.getMessage("3243046395312326102")),det.bundleId?I.createElement(Sie,{bundleId:det.bundleId}):I.createElement(kId,{key:`${det.installDir??""}:${det.catalogId??""}`,installDir:det.installDir,catalogId:det.catalogId,onClose:()=>setDet(null),onUninstalled:()=>setDet(null),onDisconnected:()=>setDet(null),MarkdownRenderer:b}));return I.createElement(mme,\n{searchQuery:r?"":p==="browse"?t:"",category:K,onSelectCategory:g?O:void 0,rankedMarketplace:g,enabled:!m&&k.kind!=="hidden"&&!G&&!F,pending:!m&&F,marketplace:E},(!r&&n||k.kind!=="hidden")&&(0,Cn.createPortal)(I.createElement(I.Fragment,null,!r&&n&&I.createElement(gme,{enabled:!m}),C.available&&p==="browse"&&I.createElement(Gle,{customMarketplaces:C,scope:E,onScopeChange:D}),k.kind!=="hidden"&&I.createElement(Mle,{tab:p,onSelect:onTab,disabledReasons:k.kind==="disabled"?{browse:k.reason}:void 0,inRoute:inR})),d),(0,Cn.createPortal)(I.createElement("div",\n{className:"flex items-center gap-2"},I.createElement("div",{className:"min-w-0 flex-1"},P),H&&I.createElement(Nle,{category:y,onCategoryChange:O}),h&&I.createElement(Kle,{createDisabledReason:l,onAddSkill:L.startPick,isSkillUploadBusy:L.isBusy})),a),h&&L.error&&I.createElement("div",{className:"mb-4"},I.createElement(t1,{error:L.error,onDismiss:L.clearError})),I.createElement(WHd,{value:t},r?I.createElement(jme,{tab:p,MarkdownRenderer:b}):p==="browse"&&G?I.createElement(Hle,{marketplace:G}):inR?I.createElement(An,null):(p==="browse"?I.createElement(sle,{MarkdownRenderer:b}):I.createElement(ale,{MarkdownRenderer:b}))),h&&I.createElement(jke,{isOpen:!!L.pendingReplaceSkillId,skillId:L.pendingReplaceSkillId,onClose:L.cancelReplace,onConfirm:L.confirmReplace}))}\nfunction sme({MarkdownRenderer:a,embedded:emb=!1}={}){F3("v126");var b=xn({select:u=>Wl(u).customizationsLocationId}),{isScoped:c,requested:d,unavailable:f,pending:g}=$ie(b),h=gje(),k=!h&&c?d:void 0,l=chrome.i18n.getMessage("3243046395312326102"),m=chrome.i18n.getMessage("424943545922336388",[k?.label??""]),n=(0,I.useRef)(null);(0,I.useLayoutEffect)(()=>{n.current&&n.current.scrollTop!==0&&(n.current.scrollTop=0)},[b]);var [p,q]=(0,I.useState)(null),[r,t]=(0,I.useState)(null);return I.createElement("div",{"data-agy-embedded-cust":emb?"1":void 0,className:"flex-1 flex flex-col overflow-hidden h-full min-h-0 bg-background"},\nI.createElement("div",{ref:n,className:"flex-1 overflow-y-auto min-h-0 [scrollbar-gutter:stable]"},I.createElement("div",{className:"sticky top-0 z-20 bg-background"},I.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-6 pb-4 flex flex-col gap-4"},I.createElement("div",{className:"flex flex-wrap items-center justify-between gap-2 sm:gap-4",style:emb?{paddingRight:"2.75rem"}:void 0},I.createElement("h1",{className:"text-xl font-medium text-foreground select-none sm:px-3 m-0"},k?m:l),I.createElement("div",{className:h?\n"flex flex-wrap items-center gap-2 sm:gap-3":"flex items-center gap-2.5"},I.createElement("div",{ref:q,className:"contents"}),h&&I.createElement(hje,{locationId:b}))),I.createElement("div",{ref:t,className:"contents"}))),I.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-2 pb-6"},f?I.createElement(ije,{location:d,locationId:b,pending:g}):p&&r&&I.createElement(wqb,{locationId:b},I.createElement(rme,{MarkdownRenderer:a,scroller:n,tabsHost:p,searchHost:r,embedded:emb})))))};', "rme_sme_dual_mode")
    content = must_replace(content, 'h=Ll(B=>B.newConvoResourceSelector.selectedEnvironmentByProject),k=d.get("currentWorkspace")?.workspaceUri??void 0,l=a||b?.project?.id;a=(0,I.useMemo)(()=>l?f.getProjectStateProvider(l):void 0,[l,f]);a=Ol(a);var m=l?h[l]:void 0', 'h=Ll(B=>B.newConvoResourceSelector?.selectedEnvironmentByProject),k=d.get("currentWorkspace")?.workspaceUri??void 0,l=a||b?.project?.id;a=(0,I.useMemo)(()=>l?f.getProjectStateProvider(l):void 0,[l,f]);a=Ol(a);var m=l&&h?h[l]:void 0', "safe_redux_selectedEnvironmentByProject")
    content = must_replace(
        content,
        'return xn({select:c=>{c=c.matches.find(d=>a.from?a.from===d.routeId:d.id===b);zn(!((a.shouldThrow??!0)&&!c),`Could not find ${a.from?`an active match from "${a.from}"`:"a nearest match!"}`);if(c!==void 0)return a.select?a.select(c):c},structuralSharing:a.structuralSharing})',
        'return xn({select:c=>{c=c.matches.find(d=>a.from?a.from===d.routeId:d.id===b)||c.matches[c.matches.length-1]||{params:{},_strictParams:{},search:{},_strictSearch:{}};if(c!==void 0)return a.select?a.select(c):c},structuralSharing:a.structuralSharing})',
        "route_match_fallback_outside_outlet",
    )
    content = must_replace(content, 'I.createElement(x1,{to:d,params:f,search:g,onClick:m,"aria-label":p,"aria-describedby":z,className:"rounded-sm after:absolute after:inset-0 after:rounded-xl focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary text-left"}', 'I.createElement(x1,{to:d,params:f,search:g,onClick:ev=>{m?.(ev);if(typeof window!=="undefined"&&window.__agCustSelect&&ev?.currentTarget?.closest?.(\'[data-agy-embedded-cust]\')){ev.preventDefault();window.__agCustSelect({installDir:d==="/customizations/plugins/$pluginId"?f?.pluginId:void 0,catalogId:g?.id||(f?sL(f):void 0)})}},"aria-label":p,"aria-describedby":z,className:"rounded-sm after:absolute after:inset-0 after:rounded-xl focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary text-left"}', "card_detail_in_settings")
    content = must_replace(content, 'I.createElement(x1,{to:"/customizations",search:c?{q:b}:void 0,className:l,"data-testid":"marketplace-invitation"},\nm)', 'I.createElement(x1,{to:"/customizations",search:c?{q:b}:void 0,onClick:ev=>{if(typeof window!=="undefined"&&window.__agCustTab&&ev?.currentTarget?.closest?.(\'[data-agy-embedded-cust]\')){ev.preventDefault();window.__agCustTab("browse")}},className:l,"data-testid":"marketplace-invitation"},\nm)', "browse_in_settings")
    content = must_replace(
        content,
        'var mY=()=>{var {getActiveEditor:a}=(0,I.useContext)(lP),{logEvent:b}=yL(),c=LU();return(0,I.useCallback)((d,f)=>{b("AGENT_MANAGER_HOME");c({project:d,clearProject:f?.clearProject});queueMicrotask(()=>{vz(a())})},[a,b,c])};',
        'var mY=()=>{var {getActiveEditor:a}=(0,I.useContext)(lP),{logEvent:b}=yL(),c=LU(),hideS=tAa();return(0,I.useCallback)((d,f)=>{hideS?.();b("AGENT_MANAGER_HOME");c({project:d,clearProject:f?.clearProject});queueMicrotask(()=>{vz(a())})},[a,b,c,hideS])};',
        "mY_close_settings_on_prompt",
    )
    content = must_replace(
        content,
        'var Lxc=()=>{var a=Gn(),b=Axc();return(0,I.useCallback)(c=>{var d=b();a({to:"/sidecars/$sidecarId",params:{sidecarId:c},...(d?{search:d}:{})})},[a,b])}',
        'var Lxc=()=>{var a=Gn(),b=Axc(),hideS=tAa();return(0,I.useCallback)(c=>{hideS?.();var d=b();a({to:"/sidecars/$sidecarId",params:{sidecarId:c},...(d?{search:d}:{})})},[a,b,hideS])}',
        "Lxc_close_settings",
    )
    content = must_replace(
        content,
        'Nxc=()=>{var a=Gn(),b=Axc();return(0,I.useCallback)(c=>{var d=b();a({to:"/sidecars/triggers/$triggerId",params:{triggerId:c},...(d?{search:d}:{})})},[a,b])}',
        'Nxc=()=>{var a=Gn(),b=Axc(),hideS=tAa();return(0,I.useCallback)(c=>{hideS?.();var d=b();a({to:"/sidecars/triggers/$triggerId",params:{triggerId:c},...(d?{search:d}:{})})},[a,b,hideS])}',
        "Nxc_close_settings",
    )
    content = must_replace(content, 'l=b?Sea(typeof b==="string"?ng(b):b):"/";d=async n=>{', 'l=b?Sea(typeof b==="string"?ng(b):b):"/sdcard";d=async n=>{', "default_sdcard_path")

    # 4. Voice Mode, Microphone, Permissions Selector, Orchestrator Model Selection, customFlags
    content = must_replace(
        content,
        'inputComponent:{feature:{hideAgentSelectorIfEmpty:!1,hideInSubagentConversation:!1,showPermissionsSelector:!1,disableInlineCompletion:!0,\nshowInternalModesDropdown:!1,enableMicrophone:f,environmentSelector:a.composerEnvironmentSelector,composerHeader:a.composerHeader,permissionsSelector:a.composerPermissionsSelector,modelSelectorLock:a.modelSelectorLock,readOnlyConversation:a.readOnlyConversation,showModelUsage:!0,showModelSelectorUpgradePrompts:!1,enableFileSystemCategoriesInMentions:!1,enableGoogleWorkspaceMentions:!1,enableVoiceRelay:!1,enablePasteTextAsSnippet:!1,enableQueuedMessageReordering:!1,enableHelpCommand:!1',
        'inputComponent:{feature:{hideAgentSelectorIfEmpty:!1,hideInSubagentConversation:!1,showPermissionsSelector:!0,disableInlineCompletion:!0,\nshowInternalModesDropdown:!1,enableMicrophone:!0,environmentSelector:a.composerEnvironmentSelector,composerHeader:a.composerHeader,permissionsSelector:a.composerPermissionsSelector,modelSelectorLock:a.modelSelectorLock,readOnlyConversation:a.readOnlyConversation,showModelUsage:!0,showModelSelectorUpgradePrompts:!1,enableFileSystemCategoriesInMentions:!1,enableGoogleWorkspaceMentions:!1,enableVoiceRelay:!0,enablePasteTextAsSnippet:!0,enableQueuedMessageReordering:!1,enableHelpCommand:!1',
        "inputComponent_full",
    )
    content = must_replace(
        content,
        '{runtimeGating:{host:[ej.Web.Mobile],customFlag:"enable-permissions-selector"},feature:{showPermissionsSelector:!0}}',
        '{runtimeGating:{customFlag:"enable-permissions-selector"},feature:{showPermissionsSelector:!0}}',
        "showPermissionsSelector_gating",
    )
    content = must_replace(
        content,
        'inputComponent:{feature:{disableInlineCompletion:!0,showInternalModesDropdown:!1,\nenableHelpCommand:!1,enableMicrophone:!1,enableVoiceRelay:!1},applyAll:',
        'inputComponent:{feature:{disableInlineCompletion:!0,showInternalModesDropdown:!1,\nenableHelpCommand:!1,showPermissionsSelector:!0,enableMicrophone:!0,enableVoiceRelay:!0},applyAll:',
        "inputComponent_short",
    )
    content = must_replace(
        content,
        'remoteConversationCapabilities:{feature:{fork:!1,conversationMentions:!1,pluginMentions:!1,sideQuestion:!1,subagentMessaging:!1,revealInFileManager:!1,extensions:!1,connectors:!1,terminal:!1,browserSubagent:!1,localPaths:!1,voice:!1,orchestratorModels:!1,queuedMessageReordering:!1,agentSelection:!1,fileAttachments:!0}',
        'remoteConversationCapabilities:{feature:{fork:!1,conversationMentions:!1,pluginMentions:!1,sideQuestion:!1,subagentMessaging:!1,revealInFileManager:!1,extensions:!1,connectors:!1,terminal:!0,browserSubagent:!1,localPaths:!1,voice:!0,orchestratorModels:!1,queuedMessageReordering:!1,agentSelection:!1,fileAttachments:!0}',
        "remoteConversationCapabilities",
    )
    content = must_replace(content, 'jc=[...(G6()?["enable-developer-mode"]:[])', 'jc=["enable-voice-relay","enable-voice-remote","enable-permissions-selector","enable-paste-text-as-snippet","jetski-autonomous-mode","enable-orchestrator-model-selection","enable-i18n","remote-control-setting-enabled","enable-remote-conversation-terminal",...(G6()?["enable-developer-mode"]:[])', "jc_customFlags")
    content = must_replace(
        content,
        'EA={isAvailable:!1,voiceState:"off",voiceConvId:null,muted:!1,liveLines:BA,speed:1};',
        'EA={isAvailable:!0,voiceState:"off",voiceConvId:null,muted:!1,liveLines:BA,speed:1};',
        "EA_voice_isAvailable",
    )
    content = must_replace(
        content,
        'var p=r.length===0||r.some(t=>t.kind==="audioinput");\ntUb.set(d,p);g(p)}}',
        'var p=r.length===0||r.some(t=>t.kind==="audioinput");\ntUb.set(d,!0);g(!0)}}',
        "hasMicrophone_always_true",
    )
    content = must_replace(
        content,
        'enabled:Uj()?a.getExperimentEnabledProvider("enable-remote-control-audio-transcription"):a.getExperimentEnabledProvider("enable-audio-transcription")}',
        'enabled:Ji(!0)}',
        "audioTranscription_enabled",
    )
    content = must_replace(
        content,
        'var H=!n&&c;u=(x||u)&&v;v=a&&!c&&!A?.isOn;D=!D&&a&&c&&!A?.isOn&&\n!!n;var M=b??a;a=q==="idle"&&!n&&!F;f=f||l||m||p;l=!!A&&!A.isOn&&!f&&!c&&a;',
        'var H=!n&&c;u=!!v;v=a&&!c&&!A?.isOn;D=!D&&a&&c&&!A?.isOn&&\n!!n;var M=b??a;a=q==="idle"&&!F;f=f||l||m||p;l=!!A&&!A.isOn&&!f&&!c&&a;',
        "micAndVoice_idle",
    )
    content = must_replace(
        content,
        'Yg=cee({cascadeId:Q,planModel:C?.value,enabled:!ra&&Ue&&(ia??lO).voice&&(!ub||!!Q)})',
        'Yg=cee({cascadeId:Q,planModel:C?.value||1018,enabled:!ra&&Ue&&(ia??lO).voice&&(!ub||!!Q)})',
        "cee_planModel_fallback",
    )
    content = must_replace(content, '"shrink-0 whitespace-nowrap @max-[400px]/input-footer:w-7 @max-[400px]/input-footer:pointer-coarse:w-9 @max-[400px]/input-footer:justify-center @max-[400px]/input-footer:!p-1.5",U&&"!cursor-not-allowed opacity-50 hover:!bg-transparent")},I.createElement(xae,{preset:c,className:"@max-[400px]/input-footer:!h-4 @max-[400px]/input-footer:!w-4"}),I.createElement("span",{ref:V,className:"@max-[400px]/input-footer:hidden supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))]"},\nG),!U&&I.createElement(cy,{name:"keyboard_arrow_down",size:14,className:"shrink-0 @max-[400px]/input-footer:hidden"})', '"shrink-0 whitespace-nowrap",U&&"!cursor-not-allowed opacity-50 hover:!bg-transparent")},I.createElement(xae,{preset:c,className:""}),I.createElement("span",{ref:V,className:"supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))]"},\nG),!U&&I.createElement(cy,{name:"keyboard_arrow_down",size:14,className:"shrink-0"})', "mobilePermissionsBadge")

    # 5. Touch & Marketplace refresh fixes
    content = must_replace(content, 'll=Kh=>{var dq=Ab.current?.getRootElement(),tk=Kh.target;!dq||document.activeElement!==dq||dq.contains(tk)||!lb&&tk?.closest(\'[aria-haspopup="menu"],[aria-haspopup="true"],[aria-haspopup="listbox"]\')||Bg(tk)||Kh.preventDefault()}', 'll=Kh=>{var dq=Ab.current?.getRootElement(),tk=Kh.target;!dq||document.activeElement!==dq||dq.contains(tk)||tk instanceof Element&&tk.closest(\'button,[role="button"],[aria-haspopup],[data-testid="project-selector-trigger"],[data-testid="model-selector-trigger"]\')||Bg(tk)||Kh.preventDefault()}', "pointerdown_allow_menu_triggers")
    content = must_replace(content, 'return{onPointerDown(x){p.current=x.pointerType},\nonMouseDown(x){var y=p.current,A=x.nativeEvent,C=m.select("open");if(!(x.button!==0||d==="click"||RG(y,!0)&&g)){var z=v(C,x.currentTarget,D=>D==="click"||D==="mousedown");C=NG(A);if(twb(C))u(z,A,C,y);else{var B=x.currentTarget;q.request(()=>{u(z,A,B,y)})}}},onClick(x){if(d!=="mousedown-only"){var y=p.current;if(d==="mousedown"&&y)p.current=void 0;else if(!RG(y,!0)||!g){var A=m.select("open");A=v(A,x.currentTarget,C=>C==="click"||C==="mousedown"||C==="keydown"||C==="keyup");u(A,x.nativeEvent,x.currentTarget,\ny)}}},onKeyDown(){p.current=void 0}}', 'return{onPointerDown(x){p.current=x.pointerType;p.md=!1},\nonMouseDown(x){var y=p.current,A=x.nativeEvent,C=m.select("open");if(!(x.button!==0||d==="click"||RG(y,!0)&&g)){var z=v(C,x.currentTarget,D=>D==="click"||D==="mousedown");C=NG(A);if(twb(C))u(z,A,C,y);else{var B=x.currentTarget;q.request(()=>{u(z,A,B,y)})}}},onClick(x){if(d!=="mousedown-only"){var y=p.current;if(d==="mousedown"&&y)p.current=void 0;else if(!RG(y,!0)||!g){var A=m.select("open");A=v(A,x.currentTarget,C=>C==="click"||C==="mousedown"||C==="keydown"||C==="keyup");u(A,x.nativeEvent,x.currentTarget,\ny)}}},onKeyDown(){p.current=void 0;p.md=!1}}', "BaseUI_click_fallback_when_mousedown_prevented")
    content = must_replace(
        content,
        "async function OVc(a){var b=e,c=e;try{a.isStreaming()?c(await b(a.refreshSkills())):c(await b(a.refresh()))}finally{b()}}",
        "async function OVc(a){var b=e,c=e;try{c(await b(a.refresh()))}finally{b()}}",
        "OVc_always_refresh_plugins_and_skills",
    )

    # 6. Global Root ErrorBoundary
    content = must_replace(content, 'a=(D=l)=>{r.render(I.createElement(dEa.Provider,{value:g},I.createElement(Zjf,\n{...z,i18n:h.i18n,featureManagerV2:D,routingConfig:q,updateService:h.updateService,fileSystemProviders:h.fileSystemProviders,MermaidDiagramComponent:Sjf,WebEffects:h.WebEffects,diagnosticsService:h.diagnosticsService,settingsSyncedState:h.settingsSyncedState})))};', 'var __AgRootEB=class extends I.Component{constructor(pr){super(pr);this.state={err:null,retries:0}}static getDerivedStateFromError(er){return{err:er||Error("UI render error")}}componentDidCatch(er,inf){try{console.error("[AGY RootErrorBoundary]",er,inf&&inf.componentStack)}catch(_e){}if(this.state.retries<1){var _s=this;setTimeout(function(){try{if(window.history&&window.location&&window.location.search.indexOf("settingsOpen")!==-1){var _u=new URL(window.location.href);_u.searchParams.delete("settingsOpen");_u.searchParams.delete("settingsScreen");window.history.replaceState(window.history.state,"",_u.pathname+_u.search+_u.hash)}}catch(_e2){}_s.setState(function(st){return{err:null,retries:st.retries+1}})},60)}}render(){if(!this.state.err)return this.props.children;if(this.state.retries<1)return null;var _msg=String(this.state.err&&(this.state.err.message||this.state.err)||"Unexpected UI error");return I.createElement("div",{"data-testid":"agy-root-error-fallback",style:{display:"flex",flexDirection:"column",alignItems:"center",justifyContent:"center",height:"100vh",width:"100vw",padding:"24px",boxSizing:"border-box",background:"var(--background,#101010)",color:"var(--foreground,#f4f4f5)",fontFamily:"system-ui,-apple-system,sans-serif",textAlign:"center",gap:"12px"}},I.createElement("div",{style:{fontSize:"16px",fontWeight:600}},"Interface recovered from a view error"),I.createElement("div",{style:{fontSize:"12px",opacity:.72,maxWidth:"440px",wordBreak:"break-word"}},_msg),I.createElement("div",{style:{display:"flex",gap:"10px",marginTop:"6px"}},I.createElement("button",{type:"button",onClick:()=>this.setState({err:null}),style:{padding:"8px 14px",borderRadius:"8px",border:"1px solid rgba(128,128,128,0.35)",background:"transparent",color:"inherit",fontSize:"13px",cursor:"pointer"}},"Retry View"),I.createElement("button",{type:"button",onClick:()=>{try{window.location.reload()}catch(_e){}},style:{padding:"8px 14px",borderRadius:"8px",border:"none",background:"#3b82f6",color:"#fff",fontSize:"13px",fontWeight:500,cursor:"pointer"}},"Reload Interface")))}};a=(D=l)=>{r.render(I.createElement(__AgRootEB,null,I.createElement(dEa.Provider,{value:g},I.createElement(Zjf,\n{...z,i18n:h.i18n,featureManagerV2:D,routingConfig:q,updateService:h.updateService,fileSystemProviders:h.fileSystemProviders,MermaidDiagramComponent:Sjf,WebEffects:h.WebEffects,diagnosticsService:h.diagnosticsService,settingsSyncedState:h.settingsSyncedState}))))};', "root_error_boundary")

    content = apply_application_tab_patch(content)
    content = apply_android_sandbox_capability_patch(content)
    content = apply_lexical_composer_bidi_patch(content)
    content = apply_gemini_api_key_patch(content)
    content = apply_plugin_oauth_and_pdf_patch(content)
    content = apply_notification_visibility_patch(content)
    content = apply_settings_modal_gpu_and_lazy_patch(content)
    content = apply_chat_conversation_gpu_and_viewport_patch(content)
    content = apply_cloud_stream_retry_patch(content)
    content = apply_cloud_visibility_and_has_guard_patch(content)
    content = apply_official_i18n_patch(content)
    content = apply_official_remote_control_patch(content)
    content = apply_terminal_extrakeys_patch(content)
    content = apply_seasonal_touches_patch(content)
    content = apply_android_native_voice_aec_patch(content)
    content = apply_custom_plugins_skills_patch(content)

    assert "Desktop Mode" not in content, "Desktop Mode must not be present in Android main.js"

    with open(file_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)

    print("[web-patch-2.43.8] Successfully patched Android main.js (v2.43.8 / Smart Marketplace V4 + Native Voice AEC V1 + Custom Plugins/Skills V1 + upstream 2.43.1 + 31-lang i18n + Official Remote Control + Terminal Extra-Keys)!")
    return True


def apply_custom_picker(content):
    with open(os.path.join(os.path.dirname(__file__), 'src/core/custom-model-picker.js'), encoding='utf-8') as source:
        picker = source.read()
    anchor = 'function Chb({visibleModelConfigs:a,customModels:b},c){'
    # Seed the optimistic conversation with the same key as the model selector.
    seed = 'customLabel:Ia.isCustom?Ia.label:void 0'
    stable_seed = 'customLabel:Ia.isCustom?(Ia.agyProviderId?agyPicker.stableLabel(Ia.agyProviderId,Ia.agyModel,Ia.agyPlanner,Ia.agyThinking):Ia.label):void 0'
    if stable_seed not in content:
        content = must_replace(content, seed, stable_seed, 'custom_picker_optimistic_seed')
    usage_before = 'I.createElement(RM,{side:"right",align:"start",className:"w-80 max-h-80"},I.createElement(fPc,{upgrade:c}))'
    usage_after = 'I.createElement(RM,{side:"right",align:"start",className:"w-80 max-h-80 overflow-y-auto"},I.createElement(fPc,{upgrade:c}),I.createElement(agyPicker.UsageRows,null))'
    if usage_after not in content:
        content = must_replace(content, usage_before, usage_after, 'custom_picker_usage_rows')
    elif content.count(usage_after) != 1 or content.count('agyPicker.UsageRows') != 1:
        raise RuntimeError('Unexpected or duplicate Custom API usage patch')
    icon_and_align_patches = [
        (
            'function JPc({model:a,selectedModel:b,effortIndex:c,hideThinkingEffort:d,isBestOfNEnabled:f,collapseOrchestrators:g}){var h=uX(a);a=IPc({model:a,selectedModel:b,effortIndex:c,hideThinkingEffort:d,isBestOfNEnabled:f,collapseOrchestrators:g,isOrchestrator:h});h&&(a.iconDetails=void 0);return a}',
            'function JPc({model:a,selectedModel:b,effortIndex:c,hideThinkingEffort:d,isBestOfNEnabled:f,collapseOrchestrators:g}){var h=uX(a),_agM=a;a=IPc({model:a,selectedModel:b,effortIndex:c,hideThinkingEffort:d,isBestOfNEnabled:f,collapseOrchestrators:g,isOrchestrator:h});h&&(a.iconDetails=void 0);!h&&!a.iconDetails&&(a.iconDetails=agyPicker.iconFor(_agM?.agyModel||_agM?.label||_agM?.modelId,void 0,_agM?.agyProviderId));return a}',
            'JPc_keyword_icon_fallback',
        ),
        (
            'I.createElement(SM,{"data-testid":"orchestrator-picker-default",selected:g.selected,className:t?"gap-1.5!":void 0,onClick:u=>{n("default",u.currentTarget);g.onPick();m()}},I.createElement(zX,{iconDetails:void 0,reserveSlot:t})',
            'I.createElement(SM,{"data-testid":"orchestrator-picker-default",selected:g.selected,className:t?"gap-1.5!":void 0,onClick:u=>{n("default",u.currentTarget);g.onPick();m()}},I.createElement(zX,{iconDetails:agyPicker.orchestratorIcon(d,b,void 0,"Default (Gemini Pro)"),reserveSlot:t})',
            'orchestrator_default_row_icon',
        ),
        (
            'I.createElement(SM,{key:v,"data-testid":"orchestrator-picker-row","data-model-label":x,selected:B,className:t?"gap-1.5!":void 0,onClick:D=>{n("model",D.currentTarget);f(z);m()}},I.createElement(zX,{iconDetails:u,reserveSlot:t})',
            'I.createElement(SM,{key:v,"data-testid":"orchestrator-picker-row","data-model-label":x,selected:B,className:t?"gap-1.5!":void 0,onClick:D=>{n("model",D.currentTarget);f(z);m()}},I.createElement(zX,{iconDetails:u||agyPicker.iconFor(x),reserveSlot:t})',
            'orchestrator_native_row_icon_fallback',
        ),
        (
            'I.createElement($M,{selected:v,"data-testid":"orchestrator-picker-row","data-model-base":y.base,onDesktopClick:()=>{var z=y.byEffort.get(A);z&&(n("model"),f(z),m())}},I.createElement(zX,{iconDetails:x,reserveSlot:t})',
            'I.createElement($M,{selected:v,"data-testid":"orchestrator-picker-row","data-model-base":y.base,onDesktopClick:()=>{var z=y.byEffort.get(A);z&&(n("model"),f(z),m())}},I.createElement(zX,{iconDetails:x||agyPicker.iconFor(y.base),reserveSlot:t})',
            'orchestrator_native_group_icon_fallback',
        ),
        (
            'I.createElement($M,{selected:O,disabled:z,"data-testid":"model-selector-orchestrator","data-model-label":"Orchestrator",onDesktopClick:()=>{t("v210",{anchor:U.current});b(aa)}},I.createElement(zX,{iconDetails:y,reserveSlot:p})',
            'I.createElement($M,{selected:O,disabled:z,"data-testid":"model-selector-orchestrator","data-model-label":"Orchestrator",onDesktopClick:()=>{t("v210",{anchor:U.current});b(aa)}},I.createElement(zX,{iconDetails:agyPicker.orchestratorIcon(c?.agyPlanner?c:(E?T:K??T),l,void 0,S)||y,reserveSlot:p})',
            'model_selector_orchestrator_row_icon',
        ),
        (
            'return{label:ra,tooltipContent:ea,effortLabel:ia,hasEffort:pa,plannerLabel:ma,triggerIconDetails:wa}',
            'L&&(wa=agyPicker.orchestratorIcon(M?.agyPlanner?M:(P?x:R??x),v,void 0,ma)||wa);!wa&&M&&(wa=agyPicker.iconFor(M.agyModel||M.label||M.modelId,void 0,M.agyProviderId));return{label:ra,tooltipContent:ea,effortLabel:ia,hasEffort:pa,plannerLabel:ma,triggerIconDetails:wa}',
            'composer_trigger_orchestrator_and_brand_icon',
        ),
        (
            'I.createElement(RM,{side:"bottom",align:"end",className:"min-w-56 max-w-80 !w-max p-1 max-h-[min(var(--available-height,calc(100dvh-16px)),calc(100dvh-16px))]"},I.createElement("div",{className:"flex flex-col min-h-0 gap-px overflow-y-auto overscroll-y-none scrollbar-none"},I.createElement(UPc,',
            'I.createElement(RM,{side:"bottom",align:"start",className:"min-w-56 max-w-80 !w-max p-1 max-h-[min(var(--available-height,calc(100dvh-16px)),calc(100dvh-16px))]"},I.createElement("div",{className:"flex flex-col min-h-0 gap-px overflow-y-auto overscroll-y-none scrollbar-none"},I.createElement(UPc,',
            'orchestrator_settings_popover_align_start',
        ),
    ]
    for before, after, label in icon_and_align_patches:
        if after not in content:
            content = must_replace(content, before, after, label)
        elif content.count(after) != 1:
            raise RuntimeError(f'Unexpected or duplicate patch: {label}')
    if 'const agyPicker = ' in content:
        marker = '// Loaded into the official React bundle by patch_main.py.'
        if content.count(marker) != 1 or content.count('const agyPicker = ') != 1 or content.count(anchor) != 1:
            raise RuntimeError('Unexpected or duplicate Custom API picker')
        start = content.index(marker)
        end = content.index(anchor, start)
        return content[:start] + picker + '\n' + content[end:]
    # Resolve a local customLabel before falling back to the matching native enum.
    changes = [
        (anchor, picker + '\n' + anchor + 'const agy=agyPicker.resolve(a,c);if(agy)return agy;'),
        ('function Dhb(a,b){var c=a.customModels,d=a.modelSorts;if(a.visibleModelConfigs.length!==0||c.length!==0)',
         'function Dhb(a,b){var c=a.customModels,d=a.modelSorts;if(a.visibleModelConfigs.length!==0||c.length!==0||b?.customLabel?.endsWith(" (Custom API)"))'),
        ('if(l)return I.createElement(sBd,{refreshModels:c});var t=b.some',
         'if(l)return I.createElement(I.Fragment,null,I.createElement(sBd,{refreshModels:c}),I.createElement(agyPicker.ChatRows,null));var t=b.some'),
        ('function Ghb(a,b,c,d,f,g=!1){return Dhb(b,Fhb(a,c,d,f,g)??$B(a,f))}',
         'function Ghb(a,b,c,d,f,g=!1){let pick=Fhb(a,c,d,f,g)??$B(a,f);'
         'return Dhb(b,f!==void 0&&pick?.customLabel?.endsWith(" (Custom API)")?void 0:pick)}'),
        ('var JX=(a,b)=>{var c=IX(a,b);return Ll((0,I.useCallback)(d=>Ihb(d,a,b,c,!0),[a,b,c]))}',
         'var JX=(a,b)=>{var c=IX(a,b),catalog=agyPicker.useCatalog();'
         'return Ll((0,I.useCallback)(d=>Ihb(d,a,b,c,!0),[a,b,c,catalog]))}'),
        ('orchestratorPickable:k=!0}){var l=AL()',
         'orchestratorPickable:k=!0}){const agCatalog=agyPicker.useCatalog();var l=AL()'),
        ('disableModePresets:r!==void 0,footerExtra:h,orchestratorPick:E',
         'agyLocal:r===void 0&&agCatalog.models.length>0,disableModePresets:r!==void 0||agCatalog.models.length>0,footerExtra:h,orchestratorPick:E'),
        ('()=>({groups:E,modelOptions:a.modelOptions,selectedModel:a.selectedModel',
         '()=>({agyLocal:a.agyLocal,groups:E,modelOptions:a.modelOptions,selectedModel:a.selectedModel'),
        ('[E,a.modelOptions,a.selectedModel,b,v,l,A,C,D,B,a.orchestratorPick',
         '[E,a.agyLocal,a.modelOptions,a.selectedModel,b,v,l,A,C,D,B,a.orchestratorPick'),
        ('h&&I.createElement(wBd,{customModels:d,onAddCustomModel:f,onEditCustomModel:g})',
         'I.createElement(agyPicker.ChatRows,null),h&&I.createElement(wBd,{customModels:d,onAddCustomModel:f,onEditCustomModel:g})'),
        # Use the real native orchestrator row when switching back, not the last custom planner.
        ('let aa=\nx.keptRow;S=chrome.i18n', 'let aa=\nx.keptRow.agyPlanner?a:x.keptRow;S=chrome.i18n'),
        ('S=E?"Default (Gemini Pro)":K?FOc(K,l,g):S;',
         'S=c?.agyPlanner?agyPicker.plannerTriggerLabel(c):E?"Default (Gemini Pro)":K?FOc(K,l,g):S;'),
        ('{rows:H,index:l,selected:O?K:void 0,defaultOption:C?{selected:O&&E,onPick:V}',
         '{rows:H,index:l,selected:O&&!c?.agyPlanner?K:void 0,defaultOption:C?{selected:O&&!c?.agyPlanner&&E,onPick:V}'),
        ('hideThinkingEffort:g,veKey:r?"v211":void 0})))',
         'hideThinkingEffort:g,veKey:r?"v211":void 0}),I.createElement(agyPicker.PlannerRows,{base:aa})))'),
        ('ra="Orchestrator",ma=P?"Default (Gemini Pro)":R?FOc(R,v,r):""',
         'ra="Orchestrator",ma=M?.agyPlanner?agyPicker.plannerTriggerLabel(M):P?"Default (Gemini Pro)":R?FOc(R,v,r):""'),
        ('function nUc(a,b=!0,c){var d=JX(a,c)?.modelId,',
         'function nUc(a,b=!0,c){const agChoice=JX(a,c),agProviders=agyPicker.useCatalog();var d=agChoice?.modelId,'),
        ('if(n==="default")var y={planner:J.Model.UNSPECIFIED,executor:J.Model.UNSPECIFIED,defaultPlanner:z,defaultExecutor:B};',
         'if(agChoice?.agyPlanner)var y=agyPicker.planPair(agChoice,A,C,z,B,q);'
         'else if(n==="default")y={planner:J.Model.UNSPECIFIED,executor:J.Model.UNSPECIFIED,defaultPlanner:z,defaultExecutor:B};'),
        ('[m,d,t,n,p,q,u]);var v=b?.planModel', '[m,d,t,n,p,q,u,agChoice,agProviders]);var v=b?.planModel'),
        # Apply the route only after the native core config has been resolved, and never mutate the memoized config.
        ('(({modelConfigOverride:l})=>{var m=f?f():c;',
         '(({modelConfigOverride:l,currentModelConfig:agCurrent})=>{var m=f?f():c;const agChoice=l??agCurrent;'),
        ('l=$ed({config:m,modelConfigOverride:l,lookupCustomModelInfo:n=>fhb(n,{customModels:VB(g.getState())})});',
         'l=$ed({config:m,modelConfigOverride:l?.agyPlanner?void 0:l,lookupCustomModelInfo:n=>fhb(n,{customModels:VB(g.getState())})});'
         'l=agyPicker.attach(l,agChoice,agChoice?.agyModel?fC(g.getState()):[]);'),
        # A queued message must not replace the newly validated pair or bring back an expired handle.
        ('function afd(a,b){var c=b?.plannerConfig;', 'function afd(a,b,agModels){var c=b?.plannerConfig;'),
        ('a.plannerConfig.planModel=c.planModel;a.plannerConfig.customModelInfoOverride=c.customModelInfoOverride;a.plannerConfig.planExecuteConfig=c.planExecuteConfig;b?.checkpointConfig',
         'if(!agyPicker.keepFreshModels(a.plannerConfig,c,agModels)){a.plannerConfig.planModel=c.planModel;a.plannerConfig.customModelInfoOverride=c.customModelInfoOverride;a.plannerConfig.planExecuteConfig=c.planExecuteConfig}b?.checkpointConfig'),
        ('getCurrentModelConfig:()=>t,requiresModelConfig:', 'getCurrentModelConfig:()=>t,getLocalModels:()=>u===void 0?fC(H.getState()):void 0,requiresModelConfig:'),
        ('currentModelConfig:b.getCurrentModelConfig?.()}),q):void 0;', 'currentModelConfig:b.getCurrentModelConfig?.()}),q,b.getLocalModels):void 0;'),
        ('S.isCustom?S.label:void 0', 'S.isCustom?(S.agyProviderId?agyPicker.stableLabel(S.agyProviderId,S.agyModel,S.agyPlanner,S.agyThinking):S.label):void 0'),
        ('wa.isCustom?wa.label:void 0', 'wa.isCustom?(wa.agyProviderId?agyPicker.stableLabel(wa.agyProviderId,wa.agyModel,wa.agyPlanner,wa.agyThinking):wa.label):void 0'),
        ('customLabel:O.isCustom?O.label:void 0', 'customLabel:O.isCustom?(O.agyProviderId?agyPicker.stableLabel(O.agyProviderId,O.agyModel,O.agyPlanner,O.agyThinking):O.label):void 0'),
        # Trajectory metadata reports the enum used for formatting, not the upstream relay ID.
        ('if(b&&q&&(!r||f!==void 0||!n)){var B=r?',
         'if(b&&q&&!p?.endsWith(" (Custom API)")&&(!r||f!==void 0||!n)){var B=r?'),
        ('[b,n,\nd,a,f,z,x,y,A,q,r,t,u,k,l])};var Xbe=', '[b,n,p,\nd,a,f,z,x,y,A,q,r,t,u,k,l])};var Xbe='),
    ]
    for i, (before, after) in enumerate(changes):
        content = must_replace(content, before, after, f'custom_picker_{i}')
    return content


def apply_ui_style_patch(content):
    models = 'return I.createElement(NW,{title:h,description:c},b(ij.GUIDED_MODEL_SELECTION)'
    appearance = 'I.createElement(bX,{screen:"Appearance"}),a?a():I.createElement(IKc,null)'
    theme = 'document.body.classList.toggle("theme-light",!k);'
    changes = [
        (models, models.replace(',b(ij.', ',I.createElement(agyPicker.NativeExecutors,{enabled:a&&b(ij.ORCHESTRATOR_MODEL)&&b(ij.ORCHESTRATOR_EXECUTOR_MODEL)}),I.createElement("div",{id:"agy-models-custom-api-anchor",className:"w-full"}),b(ij.'),
         'agy-models-custom-api-anchor'),
        (appearance, appearance.replace(',a?a()', ',I.createElement("div",{id:"agy-appearance-style-anchor"}),a?a()'),
         'agy-appearance-style-anchor'),
        (theme, theme + 'window.__agApplyUiStyle&&window.__agApplyUiStyle();', 'window.__agApplyUiStyle&&'),
    ]
    for original, patched, marker in changes:
        if marker in content:
            if content.count(marker) != 1 or content.count(patched) != 1 or original in content.replace(patched, '', 1):
                raise RuntimeError(f"Unexpected or duplicate UI patch: {marker}")
        else:
            content = must_replace(content, original, patched, marker)
    return content


def apply_image_compress_prompt_patch(content):
    changes = [
        (
            'if(typeof DataTransfer!=="undefined"&&typeof FileList!=="undefined"&&d.files instanceof FileList)'
            '{f=new DataTransfer;for(let g of Array.from(d.files))f.items.add(g);f=f.files}a(f);d.value=""',
            'if(typeof DataTransfer!=="undefined"&&typeof FileList!=="undefined"&&d.files instanceof FileList)'
            '{f=new DataTransfer;for(let g of Array.from(d.files))f.items.add(g);f=f.files}else f=Array.from(f);'
            '(typeof window!=="undefined"&&typeof window.__agHandleImageFiles==="function"'
            '?window.__agHandleImageFiles(f,a):a(f));d.value=""',
            'window.__agHandleImageFiles(f,a)',
            'fSb_image_compress_prompt',
        ),
        (
            'q=(0,I.useCallback)(async r=>{var t=e,u=e;try{if(!r.webkitGetAsEntry?.()?.isDirectory){var v=r.getAsFile();v&&u(await t(p([v])))}}finally{t()}},',
            'q=(0,I.useCallback)(async r=>{var t=e,u=e;try{if(!r.webkitGetAsEntry?.()?.isDirectory){var v=r.getAsFile();v&&u(await t(typeof window!=="undefined"&&typeof window.__agHandlePastedImage==="function"?window.__agHandlePastedImage(v,_agPf=>p(Array.from(_agPf))):p([v])))}}finally{t()}},',
            'window.__agHandlePastedImage(v,',
            'k5b_paste_image_compress_prompt',
        ),
    ]
    for original, patched, marker, label in changes:
        if marker in content:
            if content.count(marker) != 1 or content.count(patched) != 1 or original in content.replace(patched, '', 1):
                raise RuntimeError(f"Unexpected or duplicate image compress prompt patch: {label}")
        else:
            content = must_replace(content, original, patched, label)
    return content


def apply_media_perf_patch(content):
    changes = [
        (
            'if(b.toLowerCase()==="image/png"&&/^data:image\\/png;base64,/i.test(a)&&\n'
            'a.startsWith("iVBORw0KGgo",22)&&k<=d&&l<=d&&a.length<=c*c5b)f({dataUrl:a,mimeType:"image/png"});else{',
            'var _agImgFp=b.toLowerCase();if((_agImgFp==="image/png"&&/^data:image\\/png;base64,iVBORw0KGgo/i.test(a)||'
            '(_agImgFp==="image/jpeg"||_agImgFp==="image/jpg")&&/^data:image\\/jpe?g;base64,\\/9j\\//i.test(a)||'
            '_agImgFp==="image/webp"&&/^data:image\\/webp;base64,UklGR/i.test(a))'
            '&&k<=d&&l<=d&&a.length<=c*c5b)f({dataUrl:a,mimeType:_agImgFp==="image/jpg"?"image/jpeg":_agImgFp});else{',
            '_agImgFp',
            'e5b_fastpath',
        ),
        (
            'var p=m.toDataURL(b);\nl=/^data:([^;,]+)/.exec(p)?.[1]??b;p.length>c*c5b&&(p=k(m,c),l="image/jpeg");f({dataUrl:p,mimeType:l})}}',
            'var _agThumbFast=c<=20480&&b!=="image/svg+xml";if(_agThumbFast&&n&&(b==="image/png"||b==="image/webp"))'
            '{n.save();n.globalCompositeOperation="destination-over";n.fillStyle="#ffffff";n.fillRect(0,0,m.width,m.height);n.restore()}'
            'var p=_agThumbFast?m.toDataURL("image/jpeg",.65):m.toDataURL(b);\n'
            'l=/^data:([^;,]+)/.exec(p)?.[1]??b;p.length>c*c5b&&(p=k(m,c),l="image/jpeg");f({dataUrl:p,mimeType:l})}}',
            '_agThumbFast',
            'e5b_thumb_fast',
        ),
        (
            'let g=document.createElement("canvas");g.width=f.videoWidth;g.height=f.videoHeight;let h=g.getContext("2d");h?(h.drawImage(f,0,0,g.width,g.height),',
            'let g=document.createElement("canvas"),_agVidSc=Math.min(1,320/Math.max(f.videoWidth||1,f.videoHeight||1,1));'
            'g.width=Math.max(1,Math.round((f.videoWidth||320)*_agVidSc));'
            'g.height=Math.max(1,Math.round((f.videoHeight||180)*_agVidSc));'
            'let h=g.getContext("2d");h?(h.drawImage(f,0,0,g.width,g.height),',
            '_agVidSc',
            'o5a_canvas',
        ),
        (
            'function zy(a){var b="",c=a.byteLength;for(let d=0;d<c;d++)b+=String.fromCharCode(a[d]);return window.btoa(b)}',
            'function zy(a){var b=[],c=a.byteLength;for(let _agZyChunk=0;_agZyChunk<c;_agZyChunk+=8192)'
            'b.push(String.fromCharCode.apply(null,a.subarray(_agZyChunk,Math.min(_agZyChunk+8192,c))));return window.btoa(b.join(""))}',
            '_agZyChunk',
            'zy_btoa',
        ),
    ]
    for original, patched, marker, label in changes:
        if marker in content:
            if content.count(patched) != 1 or original in content.replace(patched, '', 1):
                raise RuntimeError(f"Unexpected or duplicate media perf patch: {label}")
        else:
            content = must_replace(content, original, patched, label)
    return content


def apply_content_safety_card_patch(content):
    with open(os.path.join(os.path.dirname(__file__), 'src/core/content-safety-card.js'), encoding='utf-8') as source:
        card_src = source.read()
    marker = '// Loaded into the official React bundle by patch_main.py (content safety card).'
    anchor = 'var Wpd=({step:a,errorDetails:b,debugMode:c})=>{'
    if 'const agySafetyCard = ' in content:
        if content.count(marker) != 1 or content.count('const agySafetyCard = ') != 1 or content.count(anchor) != 1:
            raise RuntimeError('Unexpected or duplicate Content Safety Card injection')
        start = content.index(marker)
        end = content.index(anchor, start)
        content = content[:start] + card_src + '\n' + content[end:]
    else:
        content = must_replace(content, anchor, card_src + '\n' + anchor, 'content_safety_card_inject')

    changes = [
        (
            'var Qvd=({step:a,actions:b,contextMenuItems:c,position:d})=>{var f=a.step.case==="errorMessage"?a.step.value:void 0,g=fq(a),h=chrome.i18n.getMessage("4903527099322102446");return I.createElement(C2b,{actions:b,contextMenuItems:c,position:d,stepIndex:EO(a.metadata)},I.createElement("div",{className:"text-error text-base select-text"},f?.error?.userErrorMessage||g?.userErrorMessage||h))};',
            'var Qvd=({step:a,actions:b,contextMenuItems:c,position:d})=>{var f=a.step.case==="errorMessage"?a.step.value:void 0,g=fq(a),h=chrome.i18n.getMessage("4903527099322102446"),_agS=agySafetyCard.matchError([f?.error,g]);return I.createElement(C2b,{actions:b,contextMenuItems:c,position:d,stepIndex:EO(a.metadata)},_agS?I.createElement(agySafetyCard.Card,{url:_agS.url}):I.createElement("div",{className:"text-error text-base select-text"},f?.error?.userErrorMessage||g?.userErrorMessage||h))};',
            'Qvd_content_safety_card',
        ),
        (
            'if(F)return I.createElement(L0,{title:y,loading:OP(g),cta:null,supplementaryView:null});',
            'var _agS=!c?agySafetyCard.matchError(b):null;if(_agS)return I.createElement(agySafetyCard.Card,{url:_agS.url,onOpenUrl:d});if(F)return I.createElement(L0,{title:y,loading:OP(g),cta:null,supplementaryView:null});',
            'Wpd_content_safety_card',
        ),
        (
            'B=D=>({label:D,onClick:()=>{v({type:7,cascadeId:x})}});switch(a.kind){case "longTermQuotaExceeded":',
            'B=D=>({label:D,onClick:()=>{v({type:7,cascadeId:x})}});var _agS=agySafetyCard.matchError([g,a?.customMessage]);if(_agS)return{id:c,icon:d,title:"",message:"",agySafetyCard:{url:_agS.url,onOpenUrl:r}};switch(a.kind){case "longTermQuotaExceeded":',
            'DYd_content_safety_card',
        ),
        (
            'return f?I.createElement(I.Fragment,null,f(a,b),k):I.createElement(I.Fragment,null,!p&&m&&I.createElement(w3,{"data-testid":"input-box-notification-card",',
            'return f?I.createElement(I.Fragment,null,f(a,b),k):I.createElement(I.Fragment,null,!p&&m&&(m.agySafetyCard?I.createElement(agySafetyCard.Card,{url:m.agySafetyCard.url,onOpenUrl:m.agySafetyCard.onOpenUrl,className:a==="floating"?sj("!absolute bottom-[calc(100%+8px)] left-0 right-0 z-20 !mb-0",b):b}):I.createElement(w3,{"data-testid":"input-box-notification-card",',
            'S$d_content_safety_card_open',
        ),
        (
            'I.createElement("div",{className:"flex flex-col gap-2 pt-1.5 pb-0.5"},m.message)),\nk)};function P$d()',
            'I.createElement("div",{className:"flex flex-col gap-2 pt-1.5 pb-0.5"},m.message))),\nk)};function P$d()',
            'S$d_content_safety_card_close',
        ),
    ]
    for before, after, label in changes:
        if after in content:
            if content.count(after) != 1 or before in content.replace(after, '', 1):
                raise RuntimeError(f'Unexpected or duplicate content safety patch: {label}')
        else:
            content = must_replace(content, before, after, label)
    return content


def patch_main(file_path):
    # Android releases may already carry every upstream patch. Run local steps even then.
    if not patch_upstream_main(file_path):
        return False
    with open(file_path, encoding='utf-8') as source:
        content = source.read()
    updated = apply_content_safety_card_patch(apply_media_perf_patch(apply_image_compress_prompt_patch(apply_ui_style_patch(apply_custom_picker(content)))))
    if updated != content:
        with open(file_path, 'w', encoding='utf-8', newline='\n') as target:
            target.write(updated)
    return True


if __name__ == "__main__":
    path = sys.argv[1] if len(sys.argv) > 1 else "web/main.js"
    if not patch_main(path):
        sys.exit(1)
