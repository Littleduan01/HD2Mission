"""Original 16-grid HUD glyphs. Only the new supply pair is added to the stratagem atlas."""
from editor import ASSETS,ROOT
from PIL import Image
stim=[
'      ####      ',
'     #OOOO#     ',
'    #WWWWWW#    ',
'   #GGGTTGGG#   ',
'    #TTTTTT#    ',
'    #HTTTTT#    ',
'    #HTWWTT#    ',
'    #WWWWWW#    ',
'    #WWWWWW#    ',
'    #HTWWTT#    ',
'    #HTTTTT#    ',
'    #TTTTTT#    ',
'   #WWWWWWWW#   ',
'    #GGTTGG#    ',
'     ######     ',
'                ']
crate=[
'       WW       ',
'      WWWW      ',
'     WW  WW     ',
'                ',
'  ############  ',
' #OOO######OOO# ',
' #WWWWW##WWWWW# ',
' #WWTWW##WWTWW# ',
' #WWWWW##WWWWW# ',
' ############## ',
' #WWWWW##WWWWW# ',
' #WWTWW##WWTWW# ',
' #WWWWW##WWWWW# ',
' #OOO######OOO# ',
'  ###      ###  ',
'                ']
palette={'#':'#0c1824','T':'#07ab85','H':'#59ffd7','W':'#fff5d7','G':'#647984','O':'#ffa425'}
def save(rows,path,scale,gray=False):
    im=Image.new("RGBA",(16,16))
    for y,row in enumerate(rows):
        assert len(row)==16
        for x,c in enumerate(row):
            if c!=' ':im.paste(palette[c],(x,y,x+1,y+1))
    if gray:im=im.convert('LA').convert('RGBA')
    path.parent.mkdir(exist_ok=True,parents=True)
    im.resize((scale*16,scale*16),Image.Resampling.NEAREST).save(path)
save(stim,ASSETS/'textures/gui/field/stim.png',1)
for gray in [False,True]:
    folder=ROOT/'mods/HD2Weapons/src/main/resources/assets/hd2weapons/textures/gui/stratagem'
    save(crate,folder/('resupply_gray.png' if gray else 'resupply.png'),4,gray)
