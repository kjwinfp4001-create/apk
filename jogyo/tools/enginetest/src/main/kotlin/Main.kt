import com.example.jogyo.*
import java.io.File
import kotlin.math.*
fun mono(p:String,sr:Int):FloatArray{val(c,s)=Dsp.readWav(File(p));return Dsp.resample(FloatArray(c[0].size){i->c.sumOf{it[i].toDouble()}.toFloat()/c.size},s,sr)}
fun cos(a:FloatArray,b:FloatArray):Float{var x=0f;var y=0f;var z=0f;for(i in a.indices){x+=a[i]*b[i];y+=a[i]*a[i];z+=b[i]*b[i]};return x/sqrt(y*z)}
fun sdr(a:FloatArray,b:FloatArray):Double{var s=0.0;var n=1e-9;for(i in a.indices){s+=a[i]*a[i];n+=(a[i]-b[i]).pow(2)};return 10*log10(s/n)}
fun main(a:Array<String>){
  // FFT 확인
  val f=Dsp.Fft(4096);val x=FloatArray(4096){sin(2*PI*37*it/4096).toFloat()};f.forward(x,FloatArray(4096));println("fft "+x.maxOf{abs(it)})
  val E=Engine({n->java.io.RandomAccessFile(System.getenv("M")+"/"+n,"r").channel.let{it.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,it.size())}},4);val out=File(System.getenv("OUT")).also{it.mkdirs()}
  val vox=mono(a[0],44100);val n=vox.size;val me=mono(a[1],22050)
  // 가짜 반주(화음+드럼)
  val ch=listOf(listOf(130.8,164.8,196.0),listOf(110.0,130.8,164.8),listOf(87.3,110.0,130.8),listOf(98.0,123.5,146.8));val R=java.util.Random(1)
  val acc=FloatArray(n){i->val t=i/44100.0;val c=ch[(t/2).toInt()%4];val u=t%.5;var v=0.0;for(q in c)for(h in 1..6)v+=sin(2*PI*q*h*t)/h/h*exp(-u*3);val d=if((t%1.0)<.06)R.nextGaussian()*exp(-(t%1.0)*60) else 0.0;(v*.09+d*.25).toFloat()}
  val g=.2f/sqrt(vox.sumOf{(it*it).toDouble()}/n).toFloat();for(i in 0 until n)vox[i]*=g
  val L=FloatArray(n){vox[it]+acc[it]};val Rr=FloatArray(n){vox[it]+acc[it]*.8f}
  var t0=System.currentTimeMillis();val s=E.separate(L,Rr){};println("분리 ${n/44100}초 → ${(System.currentTimeMillis()-t0)/1000.0}초, 섞인 상태 SDR %.1f → 분리 후 %.1f (반주 쪽 비교 %.1f)".format(sdr(vox,L),sdr(vox,s[0]),sdr(acc,s[0])))
  Dsp.writeWav(File(out,"sep.wav"),s,44100)
  val meF=E.feature(me);val srcV=Dsp.resample(vox,44100,22050);val sF=E.feature(srcV)
  if(System.getenv("GRID")!=null){for((i,c) in (if(System.getenv("GRID")=="1") listOf(Triple(.6f,2,.8f)) else if(System.getenv("GRID")=="2") listOf(Triple(.6f,2,.8f),Triple(.6f,3,.8f),Triple(.6f,4,.8f),Triple(1f,3,.8f),Triple(.2f,3,.8f),Triple(.2f,4,.8f)) else listOf(Triple(0f,1,0f),Triple(0f,1,.8f),Triple(.6f,1,0f),Triple(.6f,1,.8f),Triple(1.2f,1,.8f),Triple(0f,2,.8f),Triple(.6f,2,.8f))).withIndex()){E.push=c.first;E.passes=c.second;E.eq=c.third;Dsp.writeWav(File(out,"acap"+a[3]+"_$i.wav"),E.song(vox.copyOf(),vox.copyOf(),me,true,a[2].toInt(),.3f){_,_->},44100)};return}
  for(acap in listOf(true,false)){t0=System.currentTimeMillis();var last="";val o=E.song((if(acap)vox else L).copyOf(),(if(acap)vox else Rr).copyOf(),me,acap,a[2].toInt(),.3f){m,p->if(m!=last){last=m;println("  $m ${System.currentTimeMillis()-t0}ms")}}
   println("노래 변환 ${(System.currentTimeMillis()-t0)/1000.0}초");Dsp.writeWav(File(out,(if(acap)"acap" else "mix")+a[3]+".wav"),o,44100)
   if(acap){val r=Dsp.resample(o[0],44100,22050);val rF=E.feature(r);println("닮음: 원곡-나 %.3f, 결과-나 %.3f, 결과-원곡 %.3f".format(cos(sF,meF),cos(rF,meF),cos(rF,sF)))
    val p=Dsp.pitch(srcV,22050,220);val q=Dsp.pitch(r,22050,220);val d=ArrayList<Double>();var vv=0;for(i in p.indices)if(i<q.size&&p[i]>0){vv++;if(q[i]>0)d.add(12*log2(q[i]/p[i]).toDouble())};val md=d.sorted()[d.size/2];println("음높이 차이 중앙 %.2f반음, 옥타브 빼고 음정 맞음 %d%%, 유성 %d%%, 내 목소리 %.0fHz 원곡 %.0fHz".format(md,d.count{abs(it-(it/12).roundToInt()*12)<.6}*100/d.size,d.size*100/vv,Dsp.median(Dsp.pitch(me,22050,220)),Dsp.median(p)))}}
}
