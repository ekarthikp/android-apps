import sys
from PIL import Image
fmt,times,out,w=sys.argv[1],sys.argv[2].split(','),sys.argv[3],int(sys.argv[4])
h=w*1920//1080 if fmt=='v' else w*1080//1920; per=int(sys.argv[5]) if len(sys.argv)>5 else len(times); rows=(len(times)+per-1)//per
o=Image.new('RGB',(per*(w+6),rows*(h+6)),'#777')
for k,t in enumerate(times): o.paste(Image.open(f'/tmp/st-{fmt}-{t}.jpg').resize((w,h),Image.LANCZOS),(k%per*(w+6),k//per*(h+6)))
o.save(out)
