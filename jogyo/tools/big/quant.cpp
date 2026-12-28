// 쓰임: quant 입력 출력 종류(q4_K/q5_K/q6_K) : 말하기 뼈대(talker.blk)만 줄임
#include "gguf.h"
#include "ggml.h"
#include <cstdio>
#include <cstring>
#include <vector>
#include <string>
int main(int c,char**a){ggml_context*m=nullptr;gguf_init_params ip={false,&m};gguf_context*g=gguf_init_from_file(a[1],ip);if(!g)return 1;std::string k=a[3];ggml_type T=k=="q4"?GGML_TYPE_Q4_K:k=="q40"?GGML_TYPE_Q4_0:k=="q5"?GGML_TYPE_Q5_K:GGML_TYPE_Q6_K;
 gguf_context*o=gguf_init_empty();gguf_set_kv(o,g);ggml_init_params p={(size_t)3<<30,nullptr,false};ggml_context*w=ggml_init(p);size_t b0=0,b1=0;
 for(int64_t i=0;i<gguf_get_n_tensors(g);i++){ggml_tensor*t=ggml_get_tensor(m,gguf_get_tensor_name(g,i));b0+=ggml_nbytes(t);bool q=t->type==GGML_TYPE_Q8_0&&(!strncmp(t->name,"talker.blk",10)||!strncmp(t->name,"talker.text_embd",16));
  if(k=="q8"&&!strncmp(t->name,"talker.blk",10))q=false;
  if(!q){gguf_add_tensor(o,t);b1+=ggml_nbytes(t);continue;}
  ggml_type tt=!strncmp(t->name,"talker.text_embd",16)?GGML_TYPE_Q4_K:T;int64_t n=t->ne[0],r=t->ne[1];if(n%ggml_blck_size(tt)){gguf_add_tensor(o,t);b1+=ggml_nbytes(t);continue;}
  ggml_tensor*d=ggml_new_tensor_2d(w,tt,n,r);ggml_set_name(d,t->name);const int64_t step=4096;std::vector<float>f(n*step);const auto*tr=ggml_get_type_traits(t->type);
  for(int64_t s=0;s<r;s+=step){int64_t e=std::min(step,r-s);tr->to_float((char*)t->data+s*t->nb[1],f.data(),n*e);ggml_quantize_chunk(tt,f.data()-s*n,d->data,s*n,e,n,nullptr);}
  gguf_add_tensor(o,d);b1+=ggml_nbytes(d);}
 printf("%.0fMB -> %.0fMB\n",b0/1e6,b1/1e6);return gguf_write_to_file(o,a[2],false)?0:1;}
