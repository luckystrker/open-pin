/* FAT file store. Keep the existing mono ADPCM sync format, including its
 * payload CRC. A power cut before commit leaves a .TMP, never a listed clip. */
#ifndef _POSIX_C_SOURCE
#define _POSIX_C_SOURCE 200809L
#endif
#include "op2_card.h"
#include <fcntl.h>
#include <unistd.h>
#include "op2_adpcm.h"
#include "op2_frame.h"
#include "op2_json.h"
#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

enum { LIMIT=4096, HEADER=32, PATH_CAP=128, BLOCK=OP2_PCM_BYTES/4 };
enum { NEW, ACK, FAIL1, FAIL2, BAD, TEMP };
static const char *suffix[] = { "REC", "ACK", "F01", "F02", "BAD", "TMP" };
typedef struct {
    uint8_t id[16];
    uint32_t bytes, crc;
    unsigned state;
} clip_t;
typedef struct {
    op2_offline_t hook;
    const op2_offline_t *flash;
    char dir[80];
    uint64_t total, free;
    unsigned count;
    bool disabled, using_flash, failed;
    clip_t pending;
    op2_adpcm_state_t encoder;
    FILE *writer, *reader;
    uint8_t reading[16];
    uint32_t position;
    clip_t clips[LIMIT];
} card_t;

static void path_for(card_t *c, const uint8_t *id, unsigned state, char *out)
{
    char uuid[OP2_ID_LEN];
    op2_uuid_to_str(id, uuid);
    snprintf(out, PATH_CAP, "%s/%s.%s", c->dir, uuid, suffix[state]);
}

static clip_t *find(card_t *c, const uint8_t *id)
{
    for (unsigned i=0; i<c->count; i++)
        if (!memcmp(id,c->clips[i].id,16)) return &c->clips[i];
    return NULL;
}

static uint32_t get32(const uint8_t *p)
{
    return p[0] | (uint32_t)p[1]<<8 | (uint32_t)p[2]<<16 | (uint32_t)p[3]<<24;
}

static void put32(uint8_t *p, uint32_t v)
{
    for (int i=0; i<4; ++i) p[i] = v >> (8*i);
}

static void scan_file(card_t *c, const char *name)
{
    if (strlen(name)!=40 || name[36]!='.') return;
    clip_t clip = {0};
    for (;clip.state<TEMP;clip.state++)
        if (!strcmp(name+37,suffix[clip.state])) break;
    if (clip.state>=TEMP) return;
    char uuid[37], path[PATH_CAP];
    memcpy(uuid,name,36);
    uuid[36]=0;
    if (!op2_uuid_from_str(uuid,clip.id) || find(c,clip.id)) return;
    path_for(c,clip.id,clip.state,path);
    FILE *file=fopen(path,"rb");
    if (!file) return;
    uint8_t h[HEADER];
    bool good=fread(h,1,HEADER,file)==HEADER && !memcmp(h,"OPC1",4)
        && !memcmp(h+4,clip.id,16) && get32(h+28)==op2_crc32(h,28)
        && fseek(file,0,SEEK_END)==0;
    long size=ftell(file);
    fclose(file);
    if (!good) return;
    clip.bytes=get32(h+20);
    clip.crc=get32(h+24);
    if (clip.bytes && clip.bytes<=4800000 && clip.bytes%BLOCK==0 &&
        size==(long)(HEADER+clip.bytes)) c->clips[c->count++]=clip;
}

static bool room(card_t *c)
{
    return !c->disabled && c->count<LIMIT && c->free>=1024*1024;
}

static bool can_fit(void *ctx)
{
    card_t *c=ctx;
    if (c->using_flash) return c->flash->can_fit(c->flash->ctx);
    if (c->writer) return !c->failed && c->free>=c->pending.bytes+BLOCK+HEADER;
    return room(c) || c->flash->can_fit(c->flash->ctx);
}

static int used(void *ctx)
{
    card_t *c=ctx;
    if (!room(c)) return c->flash->used_pct(c->flash->ctx);
    return (int)(100*(c->total-c->free)/c->total);
}

static int begin(void *ctx, const uint8_t *id, uint32_t ts)
{
    card_t *c=ctx;
    if (c->writer || c->using_flash || find(c,id)) return OP2_OFFLINE_ERR;
    if (room(c)) {
        char path[PATH_CAP];
        path_for(c,id,TEMP,path);
        int fd=open(path,O_WRONLY|O_CREAT|O_EXCL,0600);
        if (fd>=0) {
            c->writer=fdopen(fd,"wb");
            if (!c->writer) close(fd);
        }
        uint8_t blank[HEADER]={0};
        if (c->writer && fwrite(blank,1,HEADER,c->writer)==HEADER) {
            memset(&c->pending,0,sizeof(c->pending));
            memcpy(c->pending.id,id,16);
            op2_adpcm_reset(&c->encoder);
            c->failed=false;
            return OP2_OFFLINE_OK;
        }
        if (c->writer) fclose(c->writer);
        c->writer=NULL;
        c->disabled=true;
    }
    int rc=c->flash->begin(c->flash->ctx,id,ts);
    c->using_flash=rc==OP2_OFFLINE_OK;
    return rc;
}

static int append(void *ctx, const uint8_t *pcm, size_t len)
{
    card_t *c=ctx;
    if (c->using_flash) return c->flash->write(c->flash->ctx,pcm,len);
    if (!c->writer || c->failed || len!=OP2_PCM_BYTES) return OP2_OFFLINE_ERR;
    if (!can_fit(c) || c->pending.bytes+BLOCK>4800000) return OP2_OFFLINE_FULL;
    int16_t samples[OP2_CHUNK_SAMPLES];
    uint8_t data[BLOCK];
    for (unsigned i=0;i<OP2_CHUNK_SAMPLES;i++)
        samples[i]=(int16_t)(pcm[2*i] | pcm[2*i+1]<<8);
    if (op2_adpcm_encode(&c->encoder,samples,OP2_CHUNK_SAMPLES,data,BLOCK)!=BLOCK ||
        fwrite(data,1,BLOCK,c->writer)!=BLOCK) {
        c->failed=c->disabled=true;
        return OP2_OFFLINE_ERR;
    }
    c->pending.crc=op2_crc32_update(c->pending.crc,data,BLOCK);
    c->pending.bytes+=BLOCK;
    return OP2_OFFLINE_OK;
}

static int finish(void *ctx, uint32_t chunks, uint32_t ms)
{
    card_t *c=ctx;
    if (c->using_flash) {
        c->using_flash=false;
        return c->flash->end(c->flash->ctx,chunks,ms);
    }
    if (!c->writer) return OP2_OFFLINE_ERR;
    clip_t *p=&c->pending;
    char temp[PATH_CAP], final[PATH_CAP];
    path_for(c,p->id,TEMP,temp);
    path_for(c,p->id,NEW,final);
    uint8_t h[HEADER]={'O','P','C','1'};
    memcpy(h+4,p->id,16);
    put32(h+20,p->bytes);
    put32(h+24,p->crc);
    put32(h+28,op2_crc32(h,28));
    FILE *f=c->writer;
    c->writer=NULL;
    bool ok=!c->failed && chunks==p->bytes/BLOCK && fflush(f)==0 &&
            fseek(f,0,SEEK_SET)==0 && fwrite(h,1,HEADER,f)==HEADER && fflush(f)==0;
    if (fclose(f)!=0) ok=false;
    if (ok && !p->bytes) return remove(temp)==0 ? OP2_OFFLINE_OK : OP2_OFFLINE_ERR;
    if (!ok || rename(temp,final)!=0) {
        c->disabled=true;
        return OP2_OFFLINE_ERR;
    }
    c->clips[c->count++]=*p;
    /* Account for cluster slack and possible directory growth until remount. */
    uint64_t cost=p->bytes+HEADER+65536;
    c->free=c->free>cost ? c->free-cost : 0;
    return OP2_OFFLINE_OK;
}

static int oldest(void *ctx, char *out, size_t cap)
{
    card_t *c=ctx;
    if (cap<OP2_ID_LEN) return OP2_OFFLINE_ERR;
    for (unsigned i=0;i<c->count;i++) {
        if (c->clips[i].state==BAD) continue;
        op2_uuid_to_str(c->clips[i].id,out);
        return OP2_OFFLINE_OK;
    }
    return c->flash->oldest(c->flash->ctx,out,cap);
}

static int list(void *ctx, uint32_t start, char *out, size_t cap, uint32_t *next)
{
    card_t *c=ctx;
    uint32_t index=0;
    clip_t *p=NULL;
    for (unsigned i=0;i<c->count;i++) {
        if (c->clips[i].state==BAD) continue;
        if (index++==start) p=&c->clips[i];
    }
    if (!p) {
        uint32_t page=0;
        int rc=c->flash->list(c->flash->ctx,start-index,out,cap,&page);
        if (next) *next=page ? page+index : 0;
        return rc;
    }
    char uuid[OP2_ID_LEN], flash_id[OP2_ID_LEN];
    op2_uuid_to_str(p->id,uuid);
    bool more=start+1<index || c->flash->oldest(c->flash->ctx,flash_id,sizeof(flash_id))==0;
    if (next) *next=more ? start+1 : 0;
    int n=snprintf(out,cap,"[{\"session_id\":\"%s\",\"codec\":\"adpcm\",\"bytes\":%u,"
                   "\"duration_ms\":%u,\"crc32\":%u,\"synced\":%s}]",uuid,
                   (unsigned)p->bytes,(unsigned)p->bytes/8,(unsigned)p->crc,
                   p->state==ACK?"true":"false");
    if (n<0 || (size_t)n>=cap) {
        if (cap) *out=0;
        return OP2_OFFLINE_ERR;
    }
    return OP2_OFFLINE_OK;
}

static void stop_read(card_t *c)
{
    if (c->reader) fclose(c->reader);
    c->reader=NULL;
}

static int frame(void *ctx, const uint8_t *id, uint32_t off, uint8_t *out, size_t cap, size_t *n)
{
    card_t *c=ctx;
    clip_t *p=find(c,id);
    *n=0;
    if (!p) return c->flash->frame(c->flash->ctx,id,off,out,cap,n);
    if (p->state==BAD || off>p->bytes) return OP2_OFFLINE_ERR;
    if (off==p->bytes) { stop_read(c); return OP2_OFFLINE_OK; }
    if (!c->reader || memcmp(id,c->reading,16)) {
        stop_read(c);
        char path[PATH_CAP];
        path_for(c,id,p->state,path);
        c->reader=fopen(path,"rb");
        if (!c->reader) return OP2_OFFLINE_ERR;
        memcpy(c->reading,id,16);
        c->position=UINT32_MAX;
    }
    size_t size=p->bytes-off < cap ? p->bytes-off : cap;
    if ((off!=c->position && fseek(c->reader,HEADER+off,SEEK_SET)!=0)
            || fread(out,1,size,c->reader)!=size) {
        stop_read(c);
        return OP2_OFFLINE_ERR;
    }
    c->position=off+size;
    *n=size;
    return OP2_OFFLINE_OK;
}

static int ack(void *ctx, const uint8_t *id, bool ok)
{
    card_t *c=ctx;
    clip_t *p=find(c,id);
    if (!p) return c->flash->mark_synced(c->flash->ctx,id,ok);
    if (p->state==BAD) return OP2_OFFLINE_ERR;
    if (p->state==ACK) return OP2_OFFLINE_OK;
    unsigned state=ok ? ACK : p->state==NEW ? FAIL1 : p->state+1;
    stop_read(c);
    char a[PATH_CAP],b[PATH_CAP];
    path_for(c,id,p->state,a);
    path_for(c,id,state,b);
    if (rename(a,b)) return OP2_OFFLINE_ERR;
    p->state=state;
    return OP2_OFFLINE_OK;
}

static int erase(void *ctx, const uint8_t *id)
{
    card_t *c=ctx;
    clip_t *p=find(c,id);
    if (!p) return c->flash->delete(c->flash->ctx,id);
    if (p->state!=ACK && p->state!=BAD) return OP2_OFFLINE_NOT_SYNCED;
    stop_read(c);
    char path[PATH_CAP];
    path_for(c,id,p->state,path);
    if (remove(path)) return OP2_OFFLINE_ERR;
    c->free+=p->bytes+HEADER;
    if (c->free>c->total) c->free=c->total;
    --c->count;
    memmove(p,p+1,(c->clips+c->count-p)*sizeof(*p));
    return OP2_OFFLINE_OK;
}

op2_offline_t *op2_card_open(const char *dir, const op2_offline_t *fallback,
                             uint64_t total, uint64_t available)
{
    if (!fallback || !dir || strlen(dir)>=80 || !total || available>total) return NULL;
    DIR *d=opendir(dir);
    if (!d) return NULL;
    card_t *c=calloc(1,sizeof(*c));
    if (!c) { closedir(d); return NULL; }
    c->flash=fallback;
    c->total=total;
    c->free=available;
    strcpy(c->dir,dir);
    struct dirent *entry;
    while (c->count<LIMIT && (entry=readdir(d))) scan_file(c,entry->d_name);
    closedir(d);
    c->hook=(op2_offline_t){.ctx=c,.begin=begin,.write=append,.end=finish,
        .list=list,.frame=frame,.oldest=oldest,.can_fit=can_fit,.used_pct=used,
        .mark_synced=ack,.delete=erase};
    return &c->hook;
}

void op2_card_close(op2_offline_t *hook)
{
    if (!hook) return;
    card_t *c=hook->ctx;
    stop_read(c);
    if (c->writer) fclose(c->writer);
    free(c);
}
