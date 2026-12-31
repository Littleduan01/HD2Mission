"""Windows OpenGL regression for the depth-only attachment used by SelectiveBloom.
Run with Python 3 on a Windows OpenGL 3.2+ desktop. The control blit deliberately
uses dissimilar formats. Drivers differ, so only the shared path must succeed.
"""
import ctypes as c
import struct
i, p, ui, f, char = c.c_int, c.c_void_p, c.c_uint, c.c_float, c.c_char_p
user, gdi, gl = c.windll.user32, c.windll.gdi32, c.windll.opengl32
def api(lib, name, result, *args):
    fn=getattr(lib,name)
    fn.restype=result
    fn.argtypes=args
    return fn
def proc(name,result,*args):
    ptr=api(gl,'wglGetProcAddress',p,char)(name.encode())
    return c.WINFUNCTYPE(result,*args)(ptr) if ptr else api(gl,name,result,*args)
def context():
    wstr=c.c_wchar_p
    win=api(user,'CreateWindowExW',p,ui,wstr,wstr,ui,i,i,i,i,p,p,p,p)(0,'STATIC','',0x80000000,0,0,1024,768,None,None,None,None)
    dc=api(user,'GetDC',p,p)(win)
    assert win and dc
    descriptor=struct.pack('<HHI20BIII',40,1,0x24,0,32,*([0]*13),24,8,0,0,0,0,0,0)
    fmt=api(gdi,'ChoosePixelFormat',i,p,char)(dc,descriptor)
    assert fmt and api(gdi,'SetPixelFormat',i,p,i,char)(dc,fmt,descriptor)
    ctx=api(gl,'wglCreateContext',p,p)(dc)
    assert ctx and api(gl,'wglMakeCurrent',i,p,p)(dc,ctx)
    print('OpenGL',api(gl,'glGetString',char,ui)(0x1f02).decode(),api(gl,'glGetString',char,ui)(0x1f01).decode())
    return win,dc,ctx
win,dc,ctx=context()
def alloc(kind):
    n=ui()
    proc('glGen'+kind,None,i,p)(1,c.byref(n))
    return n.value
bind=proc('glBindFramebuffer',None,ui,ui)
attach=proc('glFramebufferTexture2D',None,ui,ui,ui,ui,i)
ok=proc('glCheckFramebufferStatus',ui,ui)
error=proc('glGetError',ui)
target=0x8d40
depth=0x8d00
colour=0x8ce0
def tex(kind,fmt,typ):
    n=alloc('Textures')
    proc('glBindTexture',None,ui,ui)(3553,n)
    proc('glTexImage2D',None,ui,i,i,i,i,i,ui,ui,p)(3553,0,kind,24,24,0,fmt,typ,None)
    for code in (0x2800,0x2801):proc('glTexParameteri',None,ui,ui,i)(3553,code,0x2600)
    return n
def fbo():
    n=alloc('Framebuffers')
    bind(target,n)
    attach(target,colour,3553,tex(0x8058,0x1908,0x1401),0)
    return n
def depthpixels():
    pixels=(f*576)()
    proc('glReadPixels',None,i,i,i,i,ui,ui,p)(0,0,24,24,6402,0x1406,pixels)
    return bytes(pixels)
begin=proc('glBegin',None,ui)
vertex=proc('glVertex3f',None,f,f,f)
end=proc('glEnd',None)
for name,internal,fmt,typ in [('depth24',0x81a6,6402,0x1405),('depth32f_stencil8',0x8cad,0x84f9,0x8dad)]:
    scene=fbo()
    d=tex(internal,fmt,typ)
    attach(target,depth,3553,d,0)
    assert ok(target)==0x8cd5 and error()==0
    proc('glDepthMask',None,ui)(1)
    proc('glClearDepth',None,c.c_double)(.25)
    proc('glClear',None,ui)(256)
    original=depthpixels()
    bloom=fbo()
    attach(target,depth,3553,tex(0x81a6,6402,0x1405),0)
    bind(0x8ca8,scene)
    proc('glBlitFramebuffer',None,*([i]*8),ui,ui)(0,0,24,24,0,0,24,24,256,0x2600)
    old=error()
    bind(target,bloom)
    attach(target,depth,3553,0,0)
    proc('glClearColor',None,f,f,f,f)(0,0,0,0)
    proc('glClear',None,ui)(16384)
    proc('glDepthMask',None,ui)(0)
    attach(target,depth,3553,d,0)
    assert ok(target)==0x8cd5
    proc('glViewport',None,i,i,i,i)(0,0,24,24)
    proc('glEnable',None,ui)(0xb71)
    pixel=(c.c_ubyte*4)()
    for z,expected in ((.5,0),(-.75,255)):
        begin(7)
        for x,y in ((-1,-1),(1,-1),(1,1),(-1,1)):vertex(x,y,z)
        end()
        proc('glReadPixels',None,i,i,i,i,ui,ui,p)(10,10,1,1,0x1908,0x1401,pixel)
        assert pixel[0]==expected
    attach(target,depth,3553,0,0)
    bind(target,scene)
    assert original==depthpixels()
    assert error()==0
    print(name,'old_blit_error',old,'new_shared_depth_error',0,'occluded=0 visible=255 unchanged_depth=True')

api(gl,'wglMakeCurrent',i,p,p)(None,None)
api(gl,'wglDeleteContext',i,p)(ctx)
api(user,'ReleaseDC',i,p,p)(win,dc)
api(user,'DestroyWindow',i,p)(win)
