package com.mihir.tvhome;

import android.net.Uri;
import android.util.Base64;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;

/** Local ONVIF operations only. Never send credentials to a discovered different host,
 * never infer the function of a numbered relay, and never retry an actuation blindly. */
final class ImouLocalControls {
    private static final String DEVICE="http://www.onvif.org/ver10/device/wsdl";
    private static final String MEDIA="http://www.onvif.org/ver10/media/wsdl";
    private static final String PTZ="http://www.onvif.org/ver20/ptz/wsdl";
    private static final SecureRandom RANDOM=new SecureRandom();
    private final String host,user,password;
    private URL device,media,ptz;
    private String profile,nodeToken;
    private List<String> auxiliary;
    private long clockOffsetMs;
    ImouLocalControls(String address) throws Exception {
        Uri uri=Uri.parse(address);
        String h=uri.getHost(), info=uri.getUserInfo();
        if(h==null||info==null||!info.contains(":"))throw new IOException("Brak lokalnych danych logowania.");
        // Resolve once; allow only the configured private-network device.
        InetAddress ip=InetAddress.getByName(h);
        if(!ip.isSiteLocalAddress()&&!ip.isLinkLocalAddress())throw new IOException("Sterowanie dostępne tylko w sieci lokalnej.");
        host=ip.getHostAddress();
        int i=info.indexOf(':'); user=info.substring(0,i);password=info.substring(i+1);
        device=new URL("http",host,80,"/onvif/device_service");
        media=new URL("http",host,80,"/onvif/media_service");
        ptz=new URL("http",host,80,"/onvif/ptz_service");
    }

    private static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");}
    private static String b64(byte[] b){return Base64.encodeToString(b,Base64.NO_WRAP);}
    private static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private String security() throws Exception {
        byte[] nonce=new byte[20]; RANDOM.nextBytes(nonce);
        String created=Instant.ofEpochMilli(System.currentTimeMillis()+clockOffsetMs).toString();
        MessageDigest sha=MessageDigest.getInstance("SHA-1");
        sha.update(nonce);sha.update(utf8(created));sha.update(utf8(password));
        return "<wsse:Security s:mustUnderstand=\"1\"><wsse:UsernameToken><wsse:Username>"+esc(user)
          +"</wsse:Username><wsse:Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest\">"
          +b64(sha.digest())+"</wsse:Password><wsse:Nonce EncodingType=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary\">"
          +b64(nonce)+"</wsse:Nonce><wsu:Created>"+created+"</wsu:Created></wsse:UsernameToken></wsse:Security>";
    }
    private static String hex(byte[] data){
        StringBuilder b=new StringBuilder();for(byte v:data)b.append(String.format(Locale.US,"%02x",v&255));return b.toString();
    }
    private static String hash(String algorithm,String text)throws Exception{return hex(MessageDigest.getInstance(algorithm).digest(utf8(text)));}
    private static String quote(String s){return "\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\"";}
    private String digestHeader(String header,URL url)throws Exception{
        if(header==null)throw new IOException("Kamera wymaga innej metody uwierzytelniania.");
        int pos=header.toLowerCase(Locale.ROOT).indexOf("digest ");
        if(pos<0)throw new IOException("Brak obsługi HTTP Digest.");
        Map<String,String> p=new HashMap<>();
        Matcher m=Pattern.compile("([A-Za-z0-9_-]+)\\s*=\\s*(?:\"([^\"]*)\"|([^,\\s]+))").matcher(header.substring(pos+7));
        while(m.find())p.put(m.group(1).toLowerCase(Locale.ROOT),m.group(2)!=null?m.group(2):m.group(3));
        String realm=p.get("realm"),nonce=p.get("nonce");
        if(realm==null||nonce==null)throw new IOException("Niepoprawne uwierzytelnianie kamery.");
        String alg=p.getOrDefault("algorithm","MD5"), upper=alg.toUpperCase(Locale.ROOT);
        String base=upper.startsWith("SHA-256")?"SHA-256":upper.startsWith("MD5")?"MD5":null;
        if(base==null)throw new IOException("Nieobsługiwany algorytm Digest.");
        byte[] r=new byte[12];RANDOM.nextBytes(r);String cn=hex(r),nc="00000001",target=url.getFile();
        String ha1=hash(base,user+":"+realm+":"+password);
        if(upper.endsWith("-SESS"))ha1=hash(base,ha1+":"+nonce+":"+cn);
        String ha2=hash(base,"POST:"+target);
        boolean qop=p.containsKey("qop");
        if(qop&&!java.util.Arrays.asList(p.get("qop").replace(" ","").split(",")).contains("auth"))throw new IOException("Kamera wymaga nieobsługiwanego trybu Digest.");
        String response=hash(base,ha1+":"+nonce+":"+(qop?nc+":"+cn+":auth:":"")+ha2);
        return "Digest username="+quote(user)+", realm="+quote(realm)+", nonce="+quote(nonce)+", uri="+quote(target)
          +", algorithm="+alg+", response="+quote(response)+(qop?", qop=auth, nc="+nc+", cnonce="+quote(cn):upper.endsWith("-SESS")?", cnonce="+quote(cn):"")
          +(p.containsKey("opaque")?", opaque="+quote(p.get("opaque")):"");
    }
    private Document soap(URL endpoint,String ns,String action,String body,boolean auth)throws Exception{
        String envelope="<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\" xmlns:tds=\""+DEVICE
            +"\" xmlns:trt=\""+MEDIA+"\" xmlns:tptz=\""+PTZ+"\" xmlns:tt=\"http://www.onvif.org/ver10/schema\""
            +" xmlns:wsse=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd\""
            +" xmlns:wsu=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd\">"
            +"<s:Header>"+(auth?security():"")+"</s:Header><s:Body>"+body+"</s:Body></s:Envelope>";
        byte[] bytes=utf8(envelope);
        String authorization=null;
        for(int attempt=0;attempt<2;attempt++){
            HttpURLConnection c=(HttpURLConnection)endpoint.openConnection();
            try{
                c.setInstanceFollowRedirects(false);c.setConnectTimeout(2500);c.setReadTimeout(3500);
                c.setRequestMethod("POST");c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/soap+xml; charset=utf-8; action=\""+ns+"/"+action+"\"");
                c.setRequestProperty("SOAPAction","\""+ns+"/"+action+"\"");
                if(authorization!=null)c.setRequestProperty("Authorization",authorization);
                c.setFixedLengthStreamingMode(bytes.length);
                try(java.io.OutputStream out=c.getOutputStream()){out.write(bytes);}
                int status=c.getResponseCode();
                if(status==401&&attempt==0){authorization=digestHeader(c.getHeaderField("WWW-Authenticate"),endpoint);continue;}
                if(status==401||status==403)throw new IOException("ONVIF: kamera odrzuciła logowanie.");
                if(status<200||status>=300)throw new IOException("ONVIF: operacja odrzucona (HTTP "+status+").");
                ByteArrayOutputStream response=new ByteArrayOutputStream();
                try(InputStream in=c.getInputStream()){
                    byte[] buf=new byte[8192];int n;
                    while((n=in.read(buf))!=-1){if(response.size()+n>1024*1024)throw new IOException("Zbyt duża odpowiedź ONVIF.");response.write(buf,0,n);}
                }
                // Parse the UTF-8 response as characters, with DTD/entity declarations rejected
                // before parsing (Android XML providers vary in supported feature flags).
                String xml=new String(response.toByteArray(),StandardCharsets.UTF_8);
                if(xml.contains("<!DOCTYPE")||xml.contains("<!ENTITY")||xml.indexOf('\0')>=0)
                    throw new IOException("Niebezpieczna odpowiedź XML.");
                DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                try{factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);}catch(Exception ignored){}
                try{factory.setFeature("http://xml.org/sax/features/external-general-entities",false);}catch(Exception ignored){}
                try{factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);}catch(Exception ignored){}
                factory.setExpandEntityReferences(false);
                javax.xml.parsers.DocumentBuilder parser=factory.newDocumentBuilder();
                parser.setEntityResolver((publicId,systemId)->new org.xml.sax.InputSource(new java.io.StringReader("")));
                Document doc=parser.parse(new org.xml.sax.InputSource(new java.io.StringReader(xml)));
                if(doc.getElementsByTagNameNS("*","Fault").getLength()>0)throw new IOException("ONVIF: kamera nie przyjęła polecenia.");
                if(doc.getElementsByTagNameNS("*",action+"Response").getLength()==0)throw new IOException("ONVIF: nieoczekiwana odpowiedź.");
                return doc;
            }finally{c.disconnect();}
        }
        throw new IOException("ONVIF: nie udało się uwierzytelnić.");
    }
    private static Element first(Element e,String name){
        if(e==null)return null;
        NodeList list=e.getElementsByTagNameNS("*",name);
        return list.getLength()==0?null:(Element)list.item(0);
    }
    private static String val(Element e,String name){
        Element f=first(e,name);return f==null?"":f.getTextContent().trim();
    }
    private URL service(Element caps,String service,URL fallback)throws Exception{
        String address=val(first(caps,service),"XAddr");
        if(address.isEmpty())return fallback;
        URL url=new URL(address);
        // Keep the IP pinned even if the device reports a different or unusable XAddr.
        if(!"http".equalsIgnoreCase(url.getProtocol())||url.getPort()>65535||url.getUserInfo()!=null)return fallback;
        return new URL("http",host,url.getPort()>0?url.getPort():80,url.getFile());
    }
    private void connect()throws Exception{
        if(profile!=null)return;
        // Correct WS-Security clock skew from the device, when available.
        try{
            Document d=soap(device,DEVICE,"GetSystemDateAndTime","<tds:GetSystemDateAndTime/>",false);
            Element utc=first(d.getDocumentElement(),"UTCDateTime");
            Element date=first(utc,"Date"),time=first(utc,"Time");
            if(date!=null&&time!=null){
                java.time.LocalDateTime t=java.time.LocalDateTime.of(Integer.parseInt(val(date,"Year")),Integer.parseInt(val(date,"Month")),Integer.parseInt(val(date,"Day")),Integer.parseInt(val(time,"Hour")),Integer.parseInt(val(time,"Minute")),Integer.parseInt(val(time,"Second")));
                clockOffsetMs=t.toInstant(java.time.ZoneOffset.UTC).toEpochMilli()-System.currentTimeMillis();
            }
        }catch(Exception ignored){}
        try{
            Document d=soap(device,DEVICE,"GetCapabilities","<tds:GetCapabilities><tds:Category>All</tds:Category></tds:GetCapabilities>",true);
            Element caps=first(d.getDocumentElement(),"Capabilities");
            media=service(caps,"Media",media);ptz=service(caps,"PTZ",ptz);
        }catch(Exception ignored){}
        Document d=soap(media,MEDIA,"GetProfiles","<trt:GetProfiles/>",true);
        NodeList profiles=d.getElementsByTagNameNS("*","Profiles");
        Element selected=null;
        for(int i=0;i<profiles.getLength();i++){
            Element item=(Element)profiles.item(i);
            if(first(item,"PTZConfiguration")==null||item.getAttribute("token").isEmpty())continue;
            if(selected==null)selected=item;
            if("VideoSource000".equalsIgnoreCase(val(first(item,"VideoSourceConfiguration"),"SourceToken"))){selected=item;break;}
        }
        if(selected==null)throw new IOException("Kamera nie udostępnia profilu ruchomego obiektywu ONVIF.");
        profile=selected.getAttribute("token");
        nodeToken=val(first(selected,"PTZConfiguration"),"NodeToken");
    }
    private String profileXml(){return "<tptz:ProfileToken>"+esc(profile)+"</tptz:ProfileToken>";}
    void move(float x,float y)throws Exception{
        connect();
        // Device-side timeout plus explicit stop: short, bounded movement per OK press.
        String p=profileXml();
        try{
            soap(ptz,PTZ,"ContinuousMove","<tptz:ContinuousMove>"+p
              +"<tptz:Velocity><tt:PanTilt x=\""+x+"\" y=\""+y+"\"/></tptz:Velocity>"
              +"<tptz:Timeout>PT1S</tptz:Timeout></tptz:ContinuousMove>",true);
            Thread.sleep(250);
        }finally{
            try{soap(ptz,PTZ,"Stop","<tptz:Stop>"+p+"<tptz:PanTilt>true</tptz:PanTilt></tptz:Stop>",true);}
            catch(Exception ignored){} // the camera-side timeout still limits movement
        }
    }
    private List<String> getAuxiliary()throws Exception{
        if(auxiliary!=null)return auxiliary;
        connect();
        Document d=nodeToken.isEmpty()?soap(ptz,PTZ,"GetNodes","<tptz:GetNodes/>",true)
            :soap(ptz,PTZ,"GetNode","<tptz:GetNode><tptz:NodeToken>"+esc(nodeToken)+"</tptz:NodeToken></tptz:GetNode>",true);
        ArrayList<String> commands=new ArrayList<>();
        NodeList nodes=d.getElementsByTagNameNS("*","AuxiliaryCommands");
        for(int i=0;i<nodes.getLength();i++){
            String value=nodes.item(i).getTextContent().trim();
            if(value.length()<180)commands.add(value);
        }
        auxiliary=commands;return auxiliary;
    }
    private String findAuxiliary(List<String> commands,String device,boolean on){
        // Only explicit named on/off pairs; never infer a numbered alarm/relay or IR lamp.
        for(String command:commands){
            int sep=command.lastIndexOf('|');if(sep<0)continue;
            String name=command.substring(0,sep).toLowerCase(Locale.ROOT);
            if(name.contains(":"))name=name.substring(name.lastIndexOf(':')+1);
            name=name.replaceAll("[^a-z]","");
            boolean match=device.equals("siren")?name.equals("siren")||name.equals("audiblesiren")
               :name.equals("whitelight")||name.equals("spotlight")||name.equals("floodlight")||name.equals("warninglight");
            if(!match||!command.substring(sep+1).equalsIgnoreCase(on?"On":"Off"))continue;
            String opposite=command.substring(0,sep+1)+(on?"Off":"On");
            for(String other:commands)if(other.equalsIgnoreCase(opposite))return command;
        }
        return null;
    }
    private void auxiliaryCommand(String command)throws Exception{
        soap(ptz,PTZ,"SendAuxiliaryCommand","<tptz:SendAuxiliaryCommand>"+profileXml()
             +"<tptz:AuxiliaryData>"+esc(command)+"</tptz:AuxiliaryData></tptz:SendAuxiliaryCommand>",true);
    }
    boolean switchLight(boolean on)throws Exception{
        String cmd=findAuxiliary(getAuxiliary(),"light",on);
        if(cmd==null)return false;
        auxiliaryCommand(cmd);return true;
    }
    boolean siren(boolean on)throws Exception{
        List<String> commands=getAuxiliary();
        String cmd=findAuxiliary(commands,"siren",on);
        if(cmd==null)return false;
        // Require an explicit confirmed action and an advertised OFF command before enabling.
        auxiliaryCommand(cmd);return true;
    }
}
