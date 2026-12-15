import me.rerere.rikkahub.data.ai.tools.ImageFailure;
class TestImageFailure {
 static void test(Exception e,String part){String s=ImageFailure.INSTANCE.explain(e); assert s.contains(part) && !s.contains("PRIVATE") : s;}
 public static void main(String[] args){
 String[] codes={"400","401","403","404","429","503"}; String[] parts={"参数","密钥","权限","接口","额度","503"};
 for(int i=0;i<codes.length;i++)test(new Exception("Failed to generate image: "+codes[i]+" PRIVATE"),parts[i]);
 test(new java.net.SocketTimeoutException("PRIVATE"),"扣费"); test(new java.io.IOException("PRIVATE"),"网络"); test(new Exception("No b64_json in response"),"b64_json"); test(new Exception("PRIVATE"),"接口格式"); System.out.println("10 cases passed");
 }}
