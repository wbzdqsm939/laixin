import me.rerere.rikkahub.voice.*;
import java.util.*;
import kotlin.ranges.IntRange;
class TestExpression {
 public static void main(String[] args){
  short[] pcm=new short[32000];double phase=0;
  for(int i=0;i<pcm.length;i++){
   double t=i/16000.0;phase+=2*Math.PI*(180+Math.max(t-1.65,0)*270)/16000;
   if(t<.55 || t>1.12)pcm[i]=(short)((t>1.8?3000:10000)*Math.sin(phase));
  }
  var cues=Expression.INSTANCE.analyse(pcm,pcm.length,List.of(new IntRange(0,2000)));
  System.out.println(cues);assert cues.toString().contains("上扬") && cues.toString().contains("放轻");
  assert Expression.INSTANCE.analyse(pcm,pcm.length,List.of()).isEmpty();
  assert Timeline.INSTANCE.split(new short[32000],32000,List.of()).isEmpty();
  assert Timeline.INSTANCE.getEvents().keySet().containsAll(List.of("speech","bgm","laughter","applause","cry","sneeze","breath","cough","sing","speech_noise","gbg","event_unk"));
  System.out.println("4 signal and mapping checks passed");
 }
}
