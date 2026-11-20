package com.techgenius.tvoslauncher;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;

/** Xtream integration for LIVE streams only. No VOD or series API is ever requested. */
final class XtreamLiveSource {
    private XtreamLiveSource() {}
    private static String enc(String value)throws Exception{return URLEncoder.encode(value,"UTF-8").replace("+","%20");}

    static List<LiveTvData.Channel> channels(XtreamAccount.Credentials account)throws Exception {
        JSONArray categories=request(account,"get_live_categories");
        Map<String,String> names=new HashMap<>();
        for(int i=0;i<categories.length();i++){
            JSONObject category=categories.optJSONObject(i);
            if(category!=null)names.put(category.optString("category_id"),category.optString("category_name"));
        }
        JSONArray streams=request(account,"get_live_streams");
        List<LiveTvData.Channel> result=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(int i=0;i<streams.length();i++){
            JSONObject item=streams.optJSONObject(i);
            if(item==null)continue;
            String id=item.optString("stream_id","");
            String name=item.optString("name","").trim();
            if(!id.matches("[0-9]+")||name.isEmpty()||!seen.add(id))continue;
            LiveTvData.Channel channel=new LiveTvData.Channel();
            channel.id="xtream:"+id;
            channel.name=name;
            channel.sourceName=name;
            channel.logo=LiveTvData.web(item.optString("stream_icon",""));
            String category=names.get(item.optString("category_id"));
            channel.groups=category==null||category.isEmpty()?"غير مصنّفة":category;
            channel.streams.add(endpoint(id,"m3u8"));
            channel.streams.add(endpoint(id,"ts"));
            result.add(channel);
        }
        return result;
    }

    private static LiveTvData.Endpoint endpoint(String id,String extension){
        LiveTvData.Endpoint endpoint=new LiveTvData.Endpoint();
        endpoint.url="xtream://stream/"+id+"."+extension;
        endpoint.feed="Xtream Live";
        return endpoint;
    }

    static String playbackUrl(Context context,String source)throws Exception {
        if(!source.startsWith("xtream://"))return source;
        XtreamAccount.Credentials account=XtreamAccount.load(context);
        if(account==null)throw new IOException("Missing account");
        String stream=source.substring("xtream://stream/".length());
        if(!stream.matches("[0-9]+\\.(m3u8|ts)"))throw new IOException("Invalid stream");
        return account.server+"/live/"+enc(account.username)+"/"+enc(account.password)+"/"+stream;
    }

    static void migrateChannel(LiveTvData.Channel channel){
        if(!channel.id.matches("xtream:[0-9]+"))return;
        if(channel.streams.size()==2&&channel.streams.get(0).url.startsWith("xtream://"))return;
        String id=channel.id.substring("xtream:".length());
        channel.streams.clear();
        channel.streams.add(endpoint(id,"m3u8"));
        channel.streams.add(endpoint(id,"ts"));
    }

    private static JSONArray request(XtreamAccount.Credentials account,String action)throws Exception {
        String endpoint=account.server+"/player_api.php?username="+enc(account.username)
                +"&password="+enc(account.password)+"&action="+action;
        HttpURLConnection connection=(HttpURLConnection)new URL(endpoint).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept","application/json");
            connection.setRequestProperty("User-Agent","Quswis-LiveTV/1.0");
            int code=connection.getResponseCode();
            if(code!=200)throw new IOException("Xtream HTTP "+code);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=connection.getInputStream()){
                byte[] buffer=new byte[8192];int count;
                while((count=in.read(buffer))!=-1){
                    bytes.write(buffer,0,count);
                    if(bytes.size()>20*1024*1024)throw new IOException("Xtream live list is too large");
                }
            }
            return new JSONArray(bytes.toString("UTF-8"));
        } finally {
            connection.disconnect();
        }
    }
}
