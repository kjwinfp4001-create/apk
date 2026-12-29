import com.example.jogyo.*
import java.io.File
import kotlin.math.*
fun mono(p:String,sr:Int):FloatArray{val(c,s)=Dsp.readWav(File(p));return Dsp.resample(FloatArray(c[0].size){i->c.sumOf{it[i].toDouble()}.toFloat()/c.size},s,sr)}
fun sdr(a:FloatArray,b:FloatArray):Double{var s=0.0;var n=1e-9;for(i in a.indices){s+=a[i]*a[i];n+=(a[i]-b[i]).pow(2)};return 10*log10(s/n)}
/** 가짜 반주(화음+드럼) */
fun band(n:Int):FloatArray{val ch=listOf(listOf(130.8,164.8,196.0),listOf(110.0,130.8,164.8),listOf(87.3,110.0,130.8),listOf(98.0,123.5,146.8));val R=java.util.Random(1)
  return FloatArray(n){i->val t=i/44100.0;val c=ch[(t/2).toInt()%4];val u=t%.5;var v=0.0;for(q in c)for(h in 1..6)v+=sin(2*PI*q*h*t)/h/h*exp(-u*3);val d=if((t%1.0)<.06)R.nextGaussian()*exp(-(t%1.0)*60) else 0.0;(v*.09+d*.25).toFloat()}}
/** 원곡 목소리와 새 목소리의 크기 차이(dB)를 1초마다 재서 [평균, 90% 최대] */
fun level(a:FloatArray,b:FloatArray):String{val h=44100;val d=ArrayList<Double>();val x=Dsp.rms(a,h);val y=Dsp.rms(b,h);val g=Dsp.pct(x,.95)*.1f;for(i in x.indices)if(i<y.size&&x[i]>g)d.add(20*log10((y[i]+1e-6)/x[i].toDouble()));val s=d.map{abs(it)}.sorted();return "평균 %+.1fdB, 90%% 안쪽 %.1fdB, 원곡보다 3dB 넘게 작은 초 %d/%d".format(d.average(),s[(s.size*9/10).coerceAtMost(s.size-1)],d.count{it< -3},d.size)}
fun main(a:Array<String>){
  if(System.getenv("LISTEN")!=null){val m=System.getenv("M");Listener(File("$m/listen.onnx"),File("$m/listen-tokens.txt"),4).use{l->for(p in a){val(c,sr)=Dsp.readWav(File(p));val t0=System.currentTimeMillis();if(c[0].size<sr*14)println("듣기 $p | "+l.text(c[0],sr)+" | ${System.currentTimeMillis()-t0}ms") else for((i,r) in Listener.pick(c[0],sr,3).withIndex()){val z=c[0].copyOfRange(r[0],r[1]);println("듣기 고른 부분 $p $i ${r[0]/sr}~${r[1]/sr}초/${c[0].size/sr}초 | "+l.text(z,sr));Dsp.writeWav(File("cut_"+File(p).nameWithoutExtension+"_$i.wav"),listOf(z),sr)}}};return}
  if(System.getenv("HIGH")!=null){ // 높은 노래 하나를 여러 목소리·키로. a = 노래, 이름, 목소리들
    val M=System.getenv("M");val x=mono(a[0],24000);val f0=Singer.at50(x,24000);val S=Singer(File(M),4){false};val src=Dsp.clear(x,24000,f0)
    for(j in 2 until a.size){val me=mono(a[j],24000);val b=Dsp.median(Singer.at50(me,24000));for(k in listOf(0,-3,-6,-9,-12))for(sd in (if(k==0||k==-6)0..1 else 0..0)){val g=2f.pow(k/12f);val f=FloatArray(f0.size){f0[it]*g};val d=File("hk").also{it.deleteRecursively();it.mkdirs()};val t0=System.currentTimeMillis();val y=S.sing(x,f,me,0,d,sd.toLong()){_,_->};val c=Dsp.clear(y,24000,f)
      val i=f.indices.filter{f[it]>0&&src[it]>.93f};val bad={q:List<Int>->if(q.isEmpty())0f else q.count{c[it]<.91f}/q.size.toFloat()};val nm="${a[1]}_${File(a[j]).nameWithoutExtension}_${-k}_$sd";println("고음 앱 $nm ${b.roundToInt()} %.3f ${(System.currentTimeMillis()-t0)/1000f}".format(bad(i)));Dsp.writeWav(File("o/$nm.wav"),listOf(y),24000)}};return}
  if(System.getenv("SPEAK")!=null){val M=System.getenv("M");val E=Engine({_->throw IllegalStateException()},4);for(j in a.indices step 3){val x=mono(a[j],24000);val t0=System.currentTimeMillis();val y=E.speak(x,mono(a[j+1],24000),Singer(File(M),4){false},File("ks")){_,_->};println("말투 ${a[j+2]} ${x.size/24000f}초 → ${(System.currentTimeMillis()-t0)/1000f}초");Dsp.writeWav(File(a[j+2]),listOf(y),24000)};return}
  // 노래 목소리 이름 → 목소리만(이름), 반주 섞어서(이름+섞음). 앱과 같은 코드
  val M=System.getenv("M");val E=Engine({n->java.io.RandomAccessFile("$M/$n","r").channel.let{it.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,it.size())}},4);val out=File(System.getenv("OUT")).also{it.mkdirs()}
  val vox=mono(a[0],44100);val n=vox.size;val g=.12f/sqrt(vox.sumOf{(it*it).toDouble()}/n).toFloat();for(i in 0 until n)vox[i]*=g;val acc=band(n);val me=mono(a[1],24000)
  if(System.getenv("RESUME")!=null){ // 긴 노래: 중간에 멈췄다가 이어도 끝까지 한 번에 한 것과 같은지
    val gap=FloatArray(44100*6);val L=vox+gap+vox+vox;var cut=false;val run={k:File,b:Boolean->val t0=System.currentTimeMillis();var c=0;val o=try{E.song(L.copyOf(),L.copyOf(),me,true,1,0f,Singer(File(M),4){cut},k,"t",0){m,p->if(b&&m=="모델이 부르는 중"&&p>.5f)cut=true}[0]}catch(e:Engine.Stopped){null};println("앱엔진 이어하기 ${L.size/44100}초 노래, 멈춤=$b → ${(System.currentTimeMillis()-t0)/1000}초, 남은 조각 ${File(k,"t-0").list()?.size}");o}
    val x=Singer.parts(Dsp.resample(L,44100,24000),Singer.at50(L,44100));println("앱엔진 나누기 "+x.joinToString{"%.1f~%.1f".format(it[0]/50f,it[1]/50f)})
    val p=File("k1").also{it.deleteRecursively()};run(p,true);cut=false;val a1=run(p,false)!!;val b1=run(File("k2").also{it.deleteRecursively()},false)!!;println("앱엔진 이어하기 차이 %.6f, 크기 ".format(a1.indices.maxOf{abs(a1[it]-b1[it])})+level(L,b1));Dsp.writeWav(File(out,"mix.wav"),listOf(b1),44100);return}
  for(mix in listOf(false,true)){if(mix&&System.getenv("NOMIX")!=null)break;val keep=File("keep_$mix").also{it.deleteRecursively()};var last="";var t0=System.currentTimeMillis();val s0=t0;val log=StringBuilder()
    val S=Singer(File(M),4){false};val L=FloatArray(n){vox[it]+if(mix)acc[it] else 0f};val o=E.song(L,L.copyOf(),me,!mix,0,0f,S,keep,"t",System.getenv("KEY")?.toInt()?:0){m,_->if(m!=last){log.append(" $last ${(System.currentTimeMillis()-t0)/100/10.0}");t0=System.currentTimeMillis();last=m}}
    println("앱엔진 ${a[2]}${if(mix) " 섞음" else ""} 노래 ${n/44100}초 → ${(System.currentTimeMillis()-s0)/1000}초:$log")
    val v=if(mix){val q=Dsp.readWav(File(keep,"vo.wav")).first;val w=FloatArray(n){(q[0][it]+q[1][it])/2};println("앱엔진 분리 뒤 SDR %.1f".format(sdr(vox,w)));val ac=FloatArray(n){vox[it]+acc[it]-w[it]};println("앱엔진 전체 크기 섞기 전후 %.1fdB".format(20*log10(sqrt(o[0].sumOf{(it*it).toDouble()}/L.sumOf{(it*it).toDouble()}))));FloatArray(n){val s=it/11025*11025;s.toFloat()}.let{_->val v=FloatArray(n);var s=0;while(s<n){val e=min(n,s+11025);var p=0.0;var q=1e-9;for(i in s until e){p+=o[0][i]*ac[i];q+=ac[i]*ac[i]};val g=(p/q).coerceIn(.5,1.0).toFloat();for(i in s until e)v[i]=(o[0][i]-g*ac[i])/g;s=e};v}} else o[0]
    println("앱엔진 크기 ${a[2]}: "+level(vox,v));Dsp.writeWav(File(out,a[2].replaceFirst("_",(if(mix)"섞음" else "")+"_")+".wav"),listOf(v),44100);if(mix)Dsp.writeWav(File(out,"mix.wav"),o,44100)}
  println("앱엔진 메모리 "+File("/proc/self/status").readLines().filter{it.startsWith("VmHWM")||it.startsWith("RssAnon")}.joinToString(" "))
}
