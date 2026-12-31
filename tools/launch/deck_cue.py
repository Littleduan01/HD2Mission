"""Original procedural bridge cue. Pass the local libsndfile shared library as argv[1]."""
import ctypes as c
from math import sin, exp, pi, tanh
from pathlib import Path
import random
import sys

RATE=44100
rng=random.Random(16)
def ramp(t,a,b):
    u=min(1,max(0,(t-a)/(b-a)))
    return u*u*(3-2*u)
def horn(t):
    if not 0<t<.88: return 0.
    p=2*pi*(398*t+7.4*(exp(-t*17)-1)+.55*sin(t*6))
    q=2*pi*(491*t+9.0*(exp(-t*17)-1)+.68*sin(t*6))
    return (.16*sin(p)+.12*sin(q)+.048*sin(2*p)+.018*sin(3*q)+.056*sin(p*.5))*ramp(t,0,.075)*(1-ramp(t,.47,.88))
def blow(t,f,decay):
    if t<0: return 0.
    return (sin(2*pi*f*t+3*(1-exp(-65*t)))+.24*sin(2*pi*2.69*f*t))*exp(-decay*t)*ramp(t,0,.004)

def synth():
    buf=[]
    low=mid=last=0.
    for i in range(3*RATE):
        t=i/RATE
        n=rng.uniform(-1,1)
        low+=.03*(n-low)
        mid+=.32*(n-mid)
        v=horn(t)+horn(t-.875)
        for start in (1.36,1.59):
            a=t-start
            if a>0:
                v+=.30*blow(a,128,19)+.11*blow(a,618,25)+.22*mid*exp(-29*a)
        a=t-2.04
        v+=.065*sin(2*pi*(46*t+3*t*t))*ramp(t,.02,1.86)
        if a>0:
            v+=.51*blow(a,54,6)+.21*blow(a,104,10)+.18*blow(a-.09,62,13)
            v+=(1.45*low+.54*mid+.15*(n-last))*ramp(a,0,.03)*exp(-2.6*a)
        last=n
        v+=.13*(buf[i-2873] if i>=2873 else 0)+.09*(buf[i-6269] if i>=6269 else 0)
        buf.append(.86*tanh(1.23*v)*(1-ramp(t,2.73,2.99)))
    return buf

class Info(c.Structure):
    _fields_=[('frames',c.c_longlong)]+[(s,c.c_int) for s in ['samplerate','channels','format','sections','seekable']]

if __name__=='__main__':
    lib=c.CDLL(sys.argv[1])
    lib.sf_open.argtypes=[c.c_char_p,c.c_int,c.POINTER(Info)]
    lib.sf_open.restype=c.c_void_p
    lib.sf_writef_float.argtypes=[c.c_void_p,c.POINTER(c.c_float),c.c_longlong]
    lib.sf_writef_float.restype=c.c_longlong
    lib.sf_close.argtypes=[c.c_void_p]
    path=Path(__file__).resolve().parents[2]/'src/main/resources/assets/hd2mission/sounds/deck_release.ogg'
    path.parent.mkdir(exist_ok=True)
    data=synth()
    info=Info(0,RATE,1,0x200060,0,0)
    stream=lib.sf_open(str(path).encode(),0x20,c.byref(info))
    if not stream: raise IOError('cannot encode Ogg Vorbis')
    try:
        count=lib.sf_writef_float(stream,(c.c_float*len(data))(*data),len(data))
        assert count==len(data)
    finally:
        lib.sf_close(stream)
    stream=lib.sf_open(str(path).encode(),0x10,c.byref(info))
    assert stream and info.frames==3*RATE and info.channels==1 and info.samplerate==RATE
    lib.sf_close(stream)
    print('Vorbis mono',info.frames,'samples, peak',round(max(map(abs,data)),4))
