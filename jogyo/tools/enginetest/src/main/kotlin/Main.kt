import com.example.jogyo.*
import java.io.File
import kotlin.math.*
fun mono(p:String,sr:Int):FloatArray{val(c,s)=Dsp.readWav(File(p));return Dsp.resample(FloatArray(c[0].size){i->c.sumOf{it[i].toDouble()}.toFloat()/c.size},s,sr)}
fun cos(a:FloatArray,b:FloatArray):Float{var x=0f;var y=0f;var z=0f;for(i in a.indices){x+=a[i]*b[i];y+=a[i]*a[i];z+=b[i]*b[i]};return x/sqrt(y*z)}
fun sdr(a:FloatArray,b:FloatArray):Double{var s=0.0;var n=1e-9;for(i in a.indices){s+=a[i]*a[i];n+=(a[i]-b[i]).pow(2)};return 10*log10(s/n)}
fun main(a:Array<String>){
  if(System.getenv("LISTEN")!=null){val m=System.getenv("M");Listener(File("$m/listen.onnx"),File("$m/listen-tokens.txt"),4).use{l->for(p in a){val(c,sr)=Dsp.readWav(File(p));val t0=System.currentTimeMillis();if(c[0].size<sr*14)println("듣기 $p | "+l.text(c[0],sr)+" | ${System.currentTimeMillis()-t0}ms") else for((i,r) in Listener.pick(c[0],sr,3).withIndex()){val z=c[0].copyOfRange(r[0],r[1]);println("듣기 고른 부분 $p $i ${r[0]/sr}~${r[1]/sr}초/${c[0].size/sr}초 | "+l.text(z,sr));Dsp.writeWav(File("cut_"+File(p).nameWithoutExtension+"_$i.wav"),listOf(z),sr)}}};return}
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
  if(System.getenv("DUET")!=null){ // 음정이 흔들리고 0.23초 늦은 노래를 바로잡는지
    val lag=(.23*44100).toInt();val r22=Dsp.resample(vox,44100,22050);val p0=Dsp.pitch(r22,22050,110);val R2=java.util.Random(3);val det=FloatArray(p0.size);var q=0.0;var w=0.0;for(i in det.indices){if(i%60==0)w=R2.nextGaussian()*1.1;q+=(w-q)*.05;det[i]=q.toFloat()}
    val bad=Dsp.shift(vox,44100,p0,220,FloatArray(p0.size){p0[it]*2f.pow(det[it]/12)});val take=FloatArray(n+lag){if(it<lag)0f else bad[it-lag]*.5f}
    fun err(z:FloatArray):String{val y=Dsp.pitch(Dsp.resample(z,44100,22050),22050,110);val d=ArrayList<Double>();for(i in p0.indices)if(i<y.size&&p0[i]>0&&y[i]>0){val c=12*log2(y[i]/p0[i]).toDouble();d.add(abs(c-(c/12).roundToInt()*12))};d.sort();return "중앙 %.2f 90%% %.2f반음".format(d[d.size/2],d[d.size*9/10])}
    println("부르기 고치기 전 "+err(bad));for(fx in listOf(.55f,.85f,1f)){val a1=L.copyOf();val b1=Rr.copyOf();val g=E.duet(a1,b1,take,fx,0f){_,_->};val z=E.separate(a1,b1){}[0];println("부르기 세기 $fx: 늦음 %.3f초(정답 0.230) 고친 뒤 ".format(g)+err(z)+" 소리 크기 %.2f".format(a1.maxOf{abs(it)}))};return}
  if(System.getenv("GRID")!=null){for((i,c) in (if(System.getenv("GRID")=="1") listOf(Triple(.6f,2,.8f)) else if(System.getenv("GRID")=="2") listOf(Triple(.6f,2,.8f),Triple(.6f,3,.8f),Triple(.6f,4,.8f),Triple(1f,3,.8f),Triple(.2f,3,.8f),Triple(.2f,4,.8f)) else listOf(Triple(0f,1,0f),Triple(0f,1,.8f),Triple(.6f,1,0f),Triple(.6f,1,.8f),Triple(1.2f,1,.8f),Triple(0f,2,.8f),Triple(.6f,2,.8f))).withIndex()){E.push=c.first;E.passes=c.second;E.eq=c.third;Dsp.writeWav(File(out,"acap"+a[3]+"_$i.wav"),E.song(vox.copyOf(),vox.copyOf(),me,true,a[2].toInt(),.3f){_,_->},44100)};return}
  for(acap in listOf(true,false)){t0=System.currentTimeMillis();var last="";val o=E.song((if(acap)vox else L).copyOf(),(if(acap)vox else Rr).copyOf(),me,acap,a[2].toInt(),.3f){m,p->if(m!=last){last=m;println("  $m ${System.currentTimeMillis()-t0}ms")}}
   println("노래 변환 ${(System.currentTimeMillis()-t0)/1000.0}초");Dsp.writeWav(File(out,(if(acap)"acap" else "mix")+a[3]+".wav"),o,44100)
   if(acap){val r=Dsp.resample(o[0],44100,22050);val rF=E.feature(r);println("닮음: 원곡-나 %.3f, 결과-나 %.3f, 결과-원곡 %.3f".format(cos(sF,meF),cos(rF,meF),cos(rF,sF)))
    val p=Dsp.pitch(srcV,22050,220);val q=Dsp.pitch(r,22050,220);val d=ArrayList<Double>();var vv=0;for(i in p.indices)if(i<q.size&&p[i]>0){vv++;if(q[i]>0)d.add(12*log2(q[i]/p[i]).toDouble())};val md=d.sorted()[d.size/2];println("음높이 차이 중앙 %.2f반음, 옥타브 빼고 음정 맞음 %d%%, 유성 %d%%, 내 목소리 %.0fHz 원곡 %.0fHz".format(md,d.count{abs(it-(it/12).roundToInt()*12)<.6}*100/d.size,d.size*100/vv,Dsp.median(Dsp.pitch(me,22050,220)),Dsp.median(p)))}}
}
