#include "qwen3_tts.h"
#include <chrono>
#include <sys/resource.h>
#include <fstream>
#include <cstdlib>
#include <cstring>
static double now(){return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();}
static long st(const char*k){std::ifstream f("/proc/self/status");std::string l;while(std::getline(f,l))if(l.rfind(k,0)==0)return atol(l.c_str()+strlen(k)+1)/1024;return 0;}
int main(int c,char**a){setenv("QWEN3_TTS_BACKEND","cpu",1);double t=now();qwen3_tts::Qwen3TTS q;if(!q.load_models(a[1]))return 1;printf("켜기 %.1f초, 메모리 %ldMB (파일 뺀 진짜 %ldMB)\n",now()-t,st("VmRSS:"),st("RssAnon:"));
 for(int i=0;i<2;i++){t=now();double f=0;int n=0;
#ifdef NEWP
 qwen3_tts::qw_progress=[&](int k){if(!f)f=now();n=k;return true;};
#endif
 qwen3_tts::tts_params p;p.language_id=2064;p.n_threads=atoi(a[5]);p.temperature=.8;p.max_audio_tokens=1500;auto r=q.synthesize_in_context_streaming(a[4],a[2],a[3],p,[&](const float*,size_t){if(!f)f=now();return true;});
 printf("뼈대 %.1f초 소리뽑기 %.1f초 / ",(r.t_generate_ms-r.t_decode_ms)/1000.,r.t_decode_ms/1000.);printf("말하기 %d: 첫소리까지 %.1f초, 전체 %.1f초, 소리 %.1f초, 진짜메모리 %ldMB 최고 %ldMB %s\n",i,f-t,now()-t,r.audio.size()/24000.,st("RssAnon:"),st("VmHWM:"),r.error_msg.c_str());if(r.success)qwen3_tts::save_audio_file(a[6],r.audio,24000);}}
