import me.rerere.rikkahub.service.*;
import java.util.*;
class TestBatch24 {
 static int total=0;
 static void check(boolean x) {if(!x)throw new AssertionError("case "+(total+1));total++;}
 public static void main(String[] args) {
 var r=RunRules.INSTANCE;
 check(r.outcome(true,false,false,false,false,false).startsWith("失败"));
 check(r.outcome(false,false,false,false,true,true).startsWith("取消"));
 check(r.outcome(true,false,false,false,false,true).startsWith("已收到"));
 check(r.outcome(true,false,false,false,true,false).startsWith("完成"));
 check(r.outcome(true,false,true,false,true,true).startsWith("失败"));
 check(r.outcome(true,false,false,true,false,true).startsWith("等待"));
 check(r.outcome(true,true,false,false,false,true).equals("已拒绝"));
 check(r.group("create_pdf").equals("docs"));check(r.group("generate_image").equals("image"));check(r.group("write_files").equals("files"));check(r.group("random").equals("other"));
 check(r.policy("off",true,true).equals("off")); check(r.policy("ask",true,false).equals("ask"));check(r.policy("auto",false,true).equals("ask"));check(r.policy("auto",false,false).equals("auto"));check(r.policy("invalid",false,false).equals("off"));
 check(r.permits(0,1,1));check(!r.permits(1,1,1));check(!r.permits(2,2,3));check(r.permits(1,2,3));check(!r.permits(0,5,0));check(!r.permits(0,0,0));check(r.permits(100,4,0));
 var m=Recall.INSTANCE;check(m.estimate("千层蛋糕")>m.estimate("cake"));check(m.estimate("abc")>m.estimate(""));
 long t=System.nanoTime();check(m.select("芒果千层",100000,i->i==2?"芒果千层":i==85000?"芒果":"测试消息").equals(List.of(2,85000)));
 System.out.println("100k synthetic keyword lookup ms "+(System.nanoTime()-t)/1000000);check(m.select("来信",4,i->"来信").equals(List.of(3,2)));System.out.println(total+" batch checks passed");
 }}
