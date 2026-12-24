#include "oxygen.h"

// 5 s at 25 Hz. Use the central 4 s after removing the local DC baseline.
// Computes on-chip heart rate (BPM) + experimental SpO2 + wear state.
enum { N=125, HZ=25, AC_N=N-HZ+1 };
static uint32_t red[N], ir[N];
static int16_t wave[AC_N];
static unsigned head, used, pending;
static uint8_t estimate, bpm_est, worn_flag;

void oxygen_reset(void)
{
    head = used = pending = estimate = bpm_est = worn_flag = 0;
}

uint8_t oxygen_bpm(void) { return bpm_est; }
uint8_t oxygen_worn(void) { return worn_flag; }

static uint32_t decode(const uint8_t *p)
{
    return ((uint32_t)(p[0]&3)<<16) | ((uint32_t)p[1]<<8) | p[2];
}

static void calculate(void)
{
    uint32_t sr=0, si=0, dr=0, di=0, ar=0, ai=0, peak=0;
    int32_t rr=0, ii=0, ri=0;
    for (unsigned i=0; i<N; ++i) {
        unsigned k=(head+i)%N;
        sr+=red[k]; si+=ir[k];
        if (i<HZ-1) continue;
        unsigned j=(k+N-HZ/2)%N;
        int32_t x=(int32_t)red[j]-(int32_t)(sr/HZ);
        int32_t y=(int32_t)ir[j]-(int32_t)(si/HZ);
        unsigned ax=x<0 ? -x : x, ay=y<0 ? -y : y;
        // Limit outliers and keep sums of squares below INT32_MAX.
        if (ax>16000 || ay>16000) { estimate = 0; bpm_est = 0; return; }
        if (ay>peak) peak=ay;
        ar+=ax; ai+=ay; dr+=red[j]; di+=ir[j];
        x/=4; y/=4;
        wave[i-HZ+1]=(int16_t)y;
        rr+=x*x; ii+=y*y; ri+=x*y;
        unsigned old=(k+N-HZ+1)%N;
        sr-=red[old]; si-=ir[old];
    }
    if (ai<AC_N*12 || ai*5>di || ai*5000<di || peak*AC_N>ai*5) {
        estimate = 0; bpm_est = 0; return;
    }

    // Find best autocorrelation peak across 40..188 bpm (lag 8..38 at 25 Hz).
    unsigned best_lag = 0;
    int64_t best_num = 0, best_den = 1;
    for (unsigned lag=8; lag<=38; ++lag) {
        int32_t dot=0, energy=0;
        for (unsigned i=lag; i<AC_N; ++i) {
            int32_t x=wave[i], y=wave[i-lag];
            dot+=x*y;
            energy+=(x*x+y*y)/2;
        }
        if (dot > 0 && energy > 0 && (int64_t)dot*10 > (int64_t)energy*6) {
            if (best_lag == 0 || (int64_t)dot * best_den > best_num * energy) {
                best_lag = lag;
                best_num = dot;
                best_den = energy;
            }
        }
    }
    if (!best_lag) { estimate = 0; bpm_est = 0; return; }
    bpm_est = (uint8_t)((HZ * 60 + best_lag / 2) / best_lag);

    if (ar<AC_N*8 || ar*5>dr || ri<=0 || (int64_t)ri*ri < (int64_t)rr*ii/4*3) {
        estimate = 0; return;
    }
    // R in thousandths. Generic quadratic fit, reject out-of-range estimates.
    uint64_t den=(uint64_t)ai*dr;
    uint64_t r=((uint64_t)ar*di*1000+den/2)/den;
    if (r<350 || r>1200) { estimate = 0; return; }
    int32_t t=(int32_t)r;
    int32_t milli=94845 + (30354*t)/1000 - (4506*t/100)*t/1000;
    if (milli<70000 || milli>100000) { estimate = 0; return; }
    estimate = (uint8_t)((milli+500)/1000);
}

uint8_t oxygen_feed(const uint8_t *p, uint8_t n)
{
    if (n>3) { oxygen_reset(); return 0; }
    for (; n; --n,p+=6) {
        uint32_t r=decode(p), i=decode(p+3);
        if (r<2000 || i<5000 || r>=260000 || i>=260000) {
            oxygen_reset();
            continue;
        }
        worn_flag = 1;
        red[head]=r; ir[head]=i;
        head=(head+1)%N;
        if (used<N) ++used;
        if (++pending>=HZ && used==N) {
            pending=0;
            calculate();
        }
    }
    return estimate;
}
