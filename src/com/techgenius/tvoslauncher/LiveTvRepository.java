package com.techgenius.tvoslauncher;

import android.content.*;import android.os.*;import android.util.JsonReader;
import org.json.*;import java.io.*;import java.net.*;import java.util.*;import java.util.concurrent.*;

/** Daily, atomic on-disk source snapshots. A bad response never destroys a successful catalogue. */
final class LiveTvRepository {
 static final ExecutorService WORK=Executors.newFixedThreadPool(2);private static final Handler MAIN=new Handler(Looper.getMainLooper());
 private static final ConcurrentHashMap<String,Object> FILE_LOCKS=new ConcurrentHashMap<>();
 private static final Object META_LOCK=new Object();private static Map<String,LiveTvData.Meta> metadata;private static Map<String,String> languages;
 private final Context app;private final File directory;final SharedPreferences prefs;private volatile List<LiveTvDubbed.Audit> audits=Collections.emptyList();
 private static volatile List<LiveTvDubbed.Audit> sharedAudits;
 private static final java.util.concurrent.atomic.AtomicBoolean warmed=new java.util.concurrent.atomic.AtomicBoolean();
 private final Map<String,String> stateCache=new LinkedHashMap<String,String>(){protected boolean removeEldestEntry(Map.Entry<String,String> e){return size()>512;}};
 private long stateMinute;
 static final class Snapshot {final List<LiveTvData.Channel> channels=new ArrayList<>(),candidates=new ArrayList<>();long updated;boolean cached,failed;String epg="",message="";int section;}
 interface Callback{void loaded(Snapshot result);}
 LiveTvRepository(Context c){app=c.getApplicationContext();directory=new File(app.getFilesDir(),"live-tv-center");prefs=app.getSharedPreferences("live_tv_center",0);if(sharedAudits!=null)audits=sharedAudits;}
 static void prewarm(Context c){if(warmed.compareAndSet(false,true)){Context app=c.getApplicationContext();WORK.execute(()->new LiveTvRepository(app).ensureAudits());}}
 private void ensureAudits(){
  if(sharedAudits==null)synchronized(META_LOCK){if(sharedAudits==null){List<LiveTvDubbed.Audit> loaded=Collections.emptyList();try(InputStream in=app.getAssets().open("live-tv/dubbed-verified.json")){ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] a=new byte[4096];int n;while((n=in.read(a))!=-1){b.write(a,0,n);if(b.size()>128*1024)throw new IOException();}loaded=Collections.unmodifiableList(LiveTvDubbed.parseAudits(b.toString("UTF-8")));}catch(Exception ignored){}sharedAudits=loaded;}}
  audits=sharedAudits;
 }
 Future<?> load(int section,boolean force,Callback callback){return WORK.submit(()->{Snapshot s=read(section,force);MAIN.post(()->callback.loaded(s));});}
 /** «البث المباشر»: the subscription's categories only. A failure message is never replaced by another one. */
 Snapshot readAccountCategories(){Snapshot s=new Snapshot();s.section=6;s.updated=System.currentTimeMillis();
  if(!XtreamAccount.has(app)){s.message="أضف بيانات حساب الاشتراك من إعدادات المركز لعرض قنوات البث المباشر.";return s;}
  try{s.channels.addAll(XtreamLiveCatalog.categories(app));if(s.channels.isEmpty())s.message="لم يرسل سيرفر الاشتراك أي قسم للبث المباشر.";}
  catch(Exception e){s.failed=true;android.util.Log.w("Quswis-Live","Xtream live categories",e);s.message=e instanceof XtreamLiveCatalog.Failure?e.getMessage():"تعذّر تحميل أقسام الاشتراك: "+e;}
  return s;}
 /** «الأفلام»: the subscription's film categories, same way as «البث المباشر». */
 Snapshot readMovieCategories(){Snapshot s=new Snapshot();s.section=7;s.updated=System.currentTimeMillis();
  if(!XtreamAccount.has(app)){s.message="أضف بيانات حساب الاشتراك من إعدادات المركز لعرض أفلامك.";return s;}
  try{s.channels.addAll(XtreamLiveCatalog.categories(app,true));if(s.channels.isEmpty())s.message="لم يرسل سيرفر الاشتراك أي قسم للأفلام.";}
  catch(Exception e){s.failed=true;android.util.Log.w("Quswis-Live","Xtream movie categories",e);s.message=e instanceof XtreamLiveCatalog.Failure?e.getMessage():"تعذّر تحميل أقسام الأفلام: "+e;}
  return s;}
 /** «المسلسلات»: the subscription's series categories, same way as «الأفلام». */
 Snapshot readSeriesCategories(){Snapshot s=new Snapshot();s.section=8;s.updated=System.currentTimeMillis();
  if(!XtreamAccount.has(app)){s.message="أضف بيانات حساب الاشتراك من إعدادات المركز لعرض مسلسلاتك.";return s;}
  try{s.channels.addAll(XtreamLiveCatalog.seriesCategories(app));if(s.channels.isEmpty())s.message="لم يرسل سيرفر الاشتراك أي قسم للمسلسلات.";}
  catch(Exception e){s.failed=true;android.util.Log.w("Quswis-Live","Xtream series categories",e);s.message=e instanceof XtreamLiveCatalog.Failure?e.getMessage():"تعذّر تحميل أقسام المسلسلات: "+e;}
  return s;}
 Snapshot read(int section,boolean force){if(section==6)return readAccountCategories();if(section==7)return readMovieCategories();if(section==8)return readSeriesCategories();directory.mkdirs();ensureAudits();Snapshot s=new Snapshot();s.section=section;android.net.ConnectivityManager network=(android.net.ConnectivityManager)app.getSystemService(Context.CONNECTIVITY_SERVICE);if(network!=null&&network.getActiveNetwork()==null){s.cached=true;s.failed=true;}try{
  ensureMetadata(force);int[] sources=section==6?new int[]{5,6,9}:section==7?new int[]{9,1,7,8}:new int[]{section};Map<String,LiveTvData.Channel> unique=new LinkedHashMap<>();
  for(int source:sources){File f=new File(directory,"list-"+source+".m3u");if(f.exists()&&(System.currentTimeMillis()-f.lastModified()>=(force?60000:LiveTvData.DAY)||prefs.getString("working_"+LiveTvDubbed.SPACETOON_ID,"").isEmpty()))try{for(LiveTvData.Channel old:LiveTvData.enrich(LiveTvData.parse(readText(f,12*1024*1024)).channels,metadata,languages,source==5?5:0))preserve(old,source);}catch(Exception ignored){}boolean fresh=fetch("https://iptv-org.github.io/iptv/"+LiveTvData.LISTS[source]+".m3u",f,12*1024*1024,force);s.failed|=!fresh;s.cached|=!fresh||System.currentTimeMillis()-f.lastModified()>LiveTvData.DAY;if(!f.exists()){for(LiveTvData.Channel kept:preserved(source))unique.put(kept.key(),LiveTvDubbed.merge(kept,unique.get(kept.key())));continue;}
   s.updated=s.updated==0?f.lastModified():Math.min(s.updated,f.lastModified());LiveTvData.Playlist p=LiveTvData.parse(readText(f,12*1024*1024));if(!p.epg.isEmpty())s.epg=p.epg;
   for(LiveTvData.Channel c:LiveTvData.enrich(p.channels,metadata,languages,section))unique.put(c.key(),LiveTvDubbed.merge(unique.get(c.key()),c));
   for(LiveTvData.Channel c:preserved(source))unique.put(c.key(),LiveTvDubbed.merge(c,unique.get(c.key())));
  }
  for(LiveTvDubbed.Audit a:audits)if(section==6&&a.kind.equals("cartoon")||section==7&&a.kind.equals("asian"))unique.put(a.channel.key(),LiveTvDubbed.merge(a.channel,unique.get(a.channel.key())));
  if(section==1||section==2||section==5||section==6){LiveTvData.Channel old=unique.get(LiveTvDubbed.SPACETOON_ID);if(old==null)old=LiveTvDubbed.spacetoon();unique.put(old.key(),old);}
  for(LiveTvData.Channel c:unique.values())LiveTvDubbed.localize(c);
  refreshSaved(unique.values());
  for(LiveTvData.Channel c:unique.values())if(section==6){if(c.arabicDeclared()&&c.animation())s.candidates.add(c);if(c.animation()&&arabicConfirmed(c))s.channels.add(c);}else if(section==7){if(LiveTvDubbed.asian(c)){s.candidates.add(c);if(arabicConfirmed(c))s.channels.add(c);}}else s.channels.add(c);
  if(metadata.isEmpty()){s.channels.clear();s.failed=true;}
  if(metadata.isEmpty())s.message="تعذّر التحقق من بيانات القنوات العامة؛ ستظل قنوات حساب الاشتراك منفصلة عن هذه البيانات.";
  // Extend only the Asian-dubbed section with the saved subscription account. This client requests LIVE streams only.
  boolean accountFailed=false;
  if(section==7&&XtreamAccount.has(app)){
   try{s.channels.addAll(XtreamLiveSource.channels(app));}
   catch(Exception accountError){accountFailed=true;s.failed=true;android.util.Log.w("Quswis-Live","Xtream live account",accountError);if(s.channels.isEmpty())s.message="تعذّر الاتصال بحساب البث المباشر. تحقق من السيرفر وبيانات الاشتراك والشبكة.";}
  }
  // Keep the real account error on screen instead of replacing it with the generic hint.
  if(s.channels.isEmpty()&&!accountFailed)s.message=section==6?"لا توجد قنوات كرتون عربية مؤكدة قابلة للتشغيل حاليًا. لغة الاسم لا تثبت الصوت. يمكنك فحص القنوات المرشحة من إعدادات المركز.":section==7?"لا توجد قنوات آسيوية مدبلجة مؤكدة من المصادر العامة أو قنوات Live في حساب الاشتراك. أضف بيانات الحساب من إعدادات المركز.":s.failed?"تعذّر تحميل القنوات. تحقق من الاتصال أو حاول التحديث.":"لا توجد قنوات متاحة في هذا القسم حاليًا";
 }catch(Exception e){s.failed=true;s.cached=true;s.message="تعذّر تحديث القنوات. آخر قائمة ناجحة تبقى محفوظة.";android.util.Log.w("Quswis-Live","Catalogue",e);}return s;}
 private void ensureMetadata(boolean force)throws Exception{synchronized(META_LOCK){File channels=new File(directory,"channels.json"),feeds=new File(directory,"feeds.json");boolean changed=fetch("https://iptv-org.github.io/api/channels.json",channels,16*1024*1024,force);changed|=fetch("https://iptv-org.github.io/api/feeds.json",feeds,24*1024*1024,force);
   if(metadata!=null&&languages!=null&&(!force||!changed))return;Map<String,LiveTvData.Meta> m=new HashMap<>();Map<String,String> l=new HashMap<>();
   if(channels.exists())try(JsonReader r=new JsonReader(new InputStreamReader(new FileInputStream(channels),"UTF-8"))){r.beginArray();while(r.hasNext()){LiveTvData.Meta c=new LiveTvData.Meta();r.beginObject();while(r.hasNext()){String k=r.nextName();if(r.peek()==android.util.JsonToken.NULL){r.nextNull();continue;}switch(k){case"id":c.id=r.nextString();break;case"name":c.name=r.nextString();break;case"country":c.country=r.nextString();break;case"website":c.website=LiveTvData.web(r.nextString());break;case"network":c.network=r.nextString();break;case"is_nsfw":c.blocked|=r.nextBoolean();break;case"closed":c.blocked=true;r.skipValue();break;case"categories":c.categories=strings(r);break;case"alt_names":String names=strings(r);for(String n:names.split(";"))if(n.matches(".*[\\u0600-\\u06FF].*")){c.arabic=n;break;}break;default:r.skipValue();}}r.endObject();m.put(c.id,c);}r.endArray();}
   if(feeds.exists())try(JsonReader r=new JsonReader(new InputStreamReader(new FileInputStream(feeds),"UTF-8"))){r.beginArray();while(r.hasNext()){String id="",feed="",lang="";boolean main=false;r.beginObject();while(r.hasNext()){String k=r.nextName();if(r.peek()==android.util.JsonToken.NULL){r.nextNull();continue;}switch(k){case"channel":id=r.nextString();break;case"id":feed=r.nextString();break;case"languages":lang=strings(r);break;case"is_main":main=r.nextBoolean();break;default:r.skipValue();}}r.endObject();l.put(id+"@"+feed,lang);if(main)l.put(id,lang);}r.endArray();}
   metadata=m;languages=l;
  }}
 private static String strings(JsonReader r)throws IOException{StringBuilder s=new StringBuilder();r.beginArray();while(r.hasNext()){if(s.length()>0)s.append(';');s.append(r.nextString());}r.endArray();return s.toString();}
 private boolean fetch(String url,File file,int limit,boolean force){synchronized(FILE_LOCKS.computeIfAbsent(file.getAbsolutePath(),key->new Object())){return fetchLocked(url,file,limit,force);}}
 private boolean fetchLocked(String url,File file,int limit,boolean force){long age=System.currentTimeMillis()-file.lastModified();if(file.exists()&&age<(force?60000:LiveTvData.DAY))return true;File temp=new File(file.getPath()+".tmp");HttpURLConnection c=null;try{
   if(Thread.currentThread().isInterrupted())return false;c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(6000);c.setReadTimeout(9000);c.setRequestProperty("User-Agent","Quswis-LiveTV/1.0");if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());int total=0;try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(temp)){byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();total+=n;if(total>limit)throw new IOException("Source exceeds limit");out.write(b,0,n);}out.getFD().sync();}
   // Validate before replacing the last successful source.
   if(url.endsWith(".m3u"))LiveTvData.parse(readText(temp,limit));else try(JsonReader r=new JsonReader(new FileReader(temp))){r.beginArray();while(r.hasNext())r.skipValue();r.endArray();}
   if(!temp.renameTo(file))throw new IOException("Atomic source replace");return true;
  }catch(Exception e){temp.delete();return false;}finally{if(c!=null)c.disconnect();}}
 static String readText(File f,int limit)throws IOException{if(f.length()>limit)throw new IOException("File too large");try(InputStream in=new FileInputStream(f);ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] a=new byte[8192];int n;while((n=in.read(a))!=-1){b.write(a,0,n);if(b.size()>limit)throw new IOException("Source too large");}return b.toString("UTF-8");}}
 void preserve(LiveTvData.Channel c,int source){synchronized(prefs){try{String slot="working_"+c.key();boolean legacy=c.id.equals(LiveTvDubbed.SPACETOON_ID)&&prefs.getString(slot,"").isEmpty();LiveTvData.Channel kept=LiveTvData.Channel.from(c.json());kept.streams.clear();for(LiveTvData.Endpoint e:c.streams)if(legacy&&e==c.streams.get(0)||prefs.getLong("success_"+e.url,0)>0)kept.streams.add(LiveTvData.Endpoint.from(e.json()));if(kept.streams.isEmpty())return;String previous=prefs.getString(slot,"");if(!previous.isEmpty())kept=LiveTvDubbed.merge(LiveTvData.Channel.from(new JSONObject(previous)),kept);Set<String> ids=new HashSet<>(prefs.getStringSet("working_ids",Collections.emptySet()));ids.add(c.key());Set<String> sources=new HashSet<>(prefs.getStringSet("working_sources_"+c.key(),Collections.emptySet()));if(source>=0)sources.add(String.valueOf(source));prefs.edit().putString(slot,kept.json().toString()).putStringSet("working_ids",ids).putStringSet("working_sources_"+c.key(),sources).apply();}catch(Exception ignored){}}}
 private List<LiveTvData.Channel> preserved(int source){List<LiveTvData.Channel> out=new ArrayList<>();for(String id:prefs.getStringSet("working_ids",Collections.emptySet()))if(prefs.getStringSet("working_sources_"+id,Collections.emptySet()).contains(String.valueOf(source))||id.equals(LiveTvDubbed.SPACETOON_ID)&&(source==1||source==2||source==5||source==6||source==9))try{out.add(LiveTvData.Channel.from(new JSONObject(prefs.getString("working_"+id,"{}"))));}catch(Exception ignored){}if(source==1||source==2||source==5||source==6||source==9){boolean found=false;for(LiveTvData.Channel c:out)if(c.id.equals(LiveTvDubbed.SPACETOON_ID))found=true;if(!found)out.add(LiveTvDubbed.spacetoon());}return out;}
 private void refreshSaved(Collection<LiveTvData.Channel> channels){synchronized(prefs){Set<String> ids=favorites();LiveTvData.Channel previous=last();String lastId=previous==null?"":previous.key();SharedPreferences.Editor editor=prefs.edit();boolean changed=false;for(LiveTvData.Channel c:channels)if(ids.contains(c.key())||c.key().equals(lastId))try{String encoded=c.json().toString();if(ids.contains(c.key())&&!encoded.equals(prefs.getString("favorite_"+c.key(),""))){editor.putString("favorite_"+c.key(),encoded);changed=true;}if(c.key().equals(lastId)&&!encoded.equals(prefs.getString("last_channel",""))){editor.putString("last_channel",encoded);changed=true;}}catch(Exception ignored){}if(changed)editor.apply();}}
 Set<String> favorites(){return new HashSet<>(prefs.getStringSet("favorites",Collections.emptySet()));}
 boolean favorite(LiveTvData.Channel c){return favorites().contains(c.key());}
 void toggle(LiveTvData.Channel c){synchronized(prefs){Set<String> ids=favorites();boolean add=!ids.remove(c.key());SharedPreferences.Editor e=prefs.edit();if(add){ids.add(c.key());try{e.putString("favorite_"+c.key(),c.json().toString());}catch(Exception ignored){}}else e.remove("favorite_"+c.key());e.putStringSet("favorites",ids).apply();}}
 List<LiveTvData.Channel> savedFavorites(){List<LiveTvData.Channel> out=new ArrayList<>();for(String id:favorites())try{out.add(LiveTvData.Channel.from(new JSONObject(prefs.getString("favorite_"+id,"{}"))));}catch(Exception ignored){}return out;}
 void remember(LiveTvData.Channel c,int section){synchronized(prefs){try{prefs.edit().putString("last_channel",c.json().toString()).putInt("last_section",section).apply();}catch(Exception ignored){}}}
 LiveTvData.Channel last(){try{String s=prefs.getString("last_channel","");return s.isEmpty()?null:LiveTvData.Channel.from(new JSONObject(s));}catch(Exception e){return null;}}
 void success(LiveTvData.Channel c,LiveTvData.Endpoint e){stateCache.clear();prefs.edit().putLong("success_"+e.url,System.currentTimeMillis()).remove("failure_"+e.url).apply();preserve(c,-1);}
 void failure(LiveTvData.Endpoint e){stateCache.clear();prefs.edit().putLong("failure_"+e.url,System.currentTimeMillis()).apply();}
 void confirmArabic(LiveTvData.Channel c,LiveTvData.Endpoint e,String evidence){if(!LiveTvDubbed.eligible(c))return;prefs.edit().putString("arabic_"+e.url,evidence).putLong("arabic_at_"+e.url,System.currentTimeMillis()).apply();}
 boolean arabicConfirmed(LiveTvData.Channel c){for(LiveTvData.Endpoint e:c.streams)if(prefs.getLong("success_"+e.url,0)>0&&!prefs.getString("arabic_"+e.url,"").isEmpty())return true;for(LiveTvDubbed.Audit a:audits)if(a.channel.key().equals(c.key()))for(LiveTvData.Endpoint original:a.channel.streams)for(LiveTvData.Endpoint current:c.streams)if(original.url.equals(current.url))return true;return false;}
 String state(LiveTvData.Channel c){long minute=System.currentTimeMillis()/60000L;if(stateMinute!=minute){stateMinute=minute;stateCache.clear();}String key=c.key(),hit=stateCache.get(key);if(hit!=null)return hit;String value=computeState(c);stateCache.put(key,value);return value;}
 private String computeState(LiveTvData.Channel c){for(LiveTvData.Endpoint e:c.streams){long ok=prefs.getLong("success_"+e.url,0),bad=prefs.getLong("failure_"+e.url,0);if(ok>bad&&ok>System.currentTimeMillis()-LiveTvData.DAY)return "نجح التشغيل سابقًا • "+LiveTvData.time(ok);}for(LiveTvData.Endpoint e:c.streams)if(prefs.getLong("failure_"+e.url,0)>0)return "تعذّر التشغيل في آخر محاولة";for(LiveTvDubbed.Audit a:audits)if(a.channel.key().equals(c.key()))return "اختُبر فيديو البث • "+LiveTvData.time(a.checked);return "لم يُختبر التشغيل بعد";}
 int section(){return Math.max(0,Math.min(LiveTvData.SECTIONS.length-1,prefs.getInt("section",0)));}void section(int n){prefs.edit().putInt("section",n).apply();}
}
