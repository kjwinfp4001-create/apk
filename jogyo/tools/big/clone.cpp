// 쓰임: clone AI폴더 < 목록(녹음\t녹음글\t할말\t나갈파일). 앱과 같은 방식으로 말하고 시간을 적음
#include "qwen3_tts.h"
#include <chrono>
#include <fstream>
#include <iostream>
#include <sstream>
#include <cstring>
#include <cstdlib>
static double now(){return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();}
static long st(const char*k){std::ifstream f("/proc/self/status");std::string l;while(std::getline(f,l))if(l.rfind(k,0)==0)return atol(l.c_str()+strlen(k)+1)/1024;return 0;}
int main(int c,char**a){setenv("QWEN3_TTS_BACKEND","cpu",1);double t=now();qwen3_tts::Qwen3TTS q;if(!q.load_models(a[1])){printf("비교 AI 못 엶 %s\n",q.get_error().c_str());return 1;}
 printf("비교 켜기 %.1f초, 전체 메모리 %ldMB (진짜 %ldMB)\n",now()-t,st("VmRSS:"),st("RssAnon:"));std::string l;
 while(std::getline(std::cin,l)){std::stringstream s(l);std::string w,r,x,o;std::getline(s,w,'\t');std::getline(s,r,'\t');std::getline(s,x,'\t');std::getline(s,o,'\t');std::string tt;std::getline(s,tt,'\t');t=now();int n=0;
  qwen3_tts::qw_progress=[&](int k){n=k;return true;};qwen3_tts::tts_params p;p.language_id=2064;p.n_threads=4;p.temperature=tt.empty()?.8f:std::stof(tt);p.max_audio_tokens=1500;p.print_timing=false;
  auto z=q.synthesize_in_context_streaming(x,w,r,p,[](const float*,size_t){return true;});double d=now()-t;if(z.success)qwen3_tts::save_audio_file(o,z.audio,24000);
  printf("시간\t%s\t%.2f\t%.2f\t%ld\t%s\n",o.c_str(),d,z.audio.size()/24000.,st("RssAnon:"),z.error_msg.c_str());fflush(stdout);}
 printf("비교 끝 메모리 최고 %ldMB, 진짜 %ldMB\n",st("VmHWM:"),st("RssAnon:"));}
