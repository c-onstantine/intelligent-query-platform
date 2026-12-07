import java.net.*; import java.io.*; import java.nio.charset.StandardCharsets;
public class EmbTest { public static void main(String[] a) throws Exception {
 URL u = new URL("https://api.siliconflow.cn/v1/embeddings");
 HttpURLConnection c=(HttpURLConnection)u.openConnection(); c.setRequestMethod("POST"); c.setDoOutput(true);
 c.setRequestProperty("Authorization","Bearer sk-lisfycutcpsxmrnsiovwvdluwzfyiwgtlpylnsfeuylkdqrg");
 c.setRequestProperty("Content-Type","application/json");
 byte[] b="{\"model\":\"BAAI/bge-m3\",\"input\":\"测试\"}".getBytes(StandardCharsets.UTF_8);
 c.getOutputStream().write(b); System.out.println(c.getResponseCode()); InputStream in=c.getResponseCode()<400?c.getInputStream():c.getErrorStream(); System.out.println(new String(in.readAllBytes(),StandardCharsets.UTF_8).substring(0,200));
}}