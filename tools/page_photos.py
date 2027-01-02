#!/usr/bin/env python3
"""Gets the photos for the pictures of the page and makes a phone's gallery out of them: named, dated and marked like photos of a Pixel, with
page.json beside them, which says who and what is on them. PageTest.kt shows that in the app. Everything but the photos is made up.

    tools/page_photos.py FOLDER
    node tools/page_maps.mjs MAPS &
    cd android; GALLERY_PAGE=FOLDER gradle :app:testDebugUnitTest --tests '*Page*Test'; cd ..
    tools/page_pictures.py android/app/build/page
    tools/page_films.py android/app/build/page

The photos are from Pexels; docs/pictures/CREDITS.md names them all. A photo that is added here has to be added there. Only adults get a name.
Needs Python 3 with Pillow.
"""
import datetime as D
import hashlib
import json
import os
import pathlib
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from PIL import Image
from PIL.TiffImagePlugin import IFDRational as Q

OUT = pathlib.Path(sys.argv[1])
RAW = OUT.parent / (OUT.name + "-raw")

# Number on Pexels, album, day and time, place, "fav" for a favorite.
NY=(40.7537,-73.9832); GC=(40.7522,-73.9776)
HOME=(40.6782,-73.9442)
FUSHIMI=(34.9671,135.7727); YASAKA=(34.9986,135.7793); NARA=(34.6851,135.8430); FUJI=(35.5013,138.8015); SHIBUYA=(35.6595,139.7005); TOKYO=(35.6938,139.7034)
SELJA=(63.6156,-19.9886); SKOGA=(63.5321,-19.5114); KIRK=(64.9417,-23.3069); JOK=(64.0784,-16.2306); VIK=(63.4044,-19.0450); DYR=(63.4025,-19.1290)
ELLA=(6.8768,81.0608); ELLAT=(6.8667,81.0466); TEA=(6.9497,80.7891); SIGI=(7.9570,80.7603); MIRI=(5.9443,80.4585); DONDRA=(5.9214,80.5942); UDA=(6.4745,80.8988); COL=(6.9271,79.8585)
MARA=(-1.3733,36.8590); AMBO=(-2.6527,37.2606); NAKU=(-0.3855,36.1010); HAPU=(6.7690,80.9575); MONI=(34.0083,-118.4988); BOST=(42.3554,-71.0656)
ROT=(-8.5069,115.2625)
PHOTOS=[
# Camera: a Saturday with friends and the animals at home
(17157850,'Camera','2026-11-28T17:42:10',HOME,'fav'),
(29134570,'Camera','2026-11-28T17:31:05',HOME,''),
(14492412,'Camera','2026-11-14T10:20:44',HOME,''),
(30502943,'Camera','2026-11-28T17:02:31',HOME,'fav'),
(6140651,'Camera','2026-11-28T14:26:12',GC,'fav'),
(6140663,'Camera','2026-11-28T14:26:07',GC,''),
(6140410,'Camera','2026-11-28T13:51:48',NY,'fav'),
(6140394,'Camera','2026-11-14T12:38:20',NY,''),
(6140369,'Camera','2026-11-28T12:05:33',NY,''),
(34579317,'Camera','2026-11-28T10:41:02',NY,''),
(2732666,'Camera','2026-11-28T09:12:55',HOME,''),
(6140373,'Camera','2026-11-14T14:57:09',NY,''),
(6140430,'Camera','2026-11-14T13:22:09',NY,''),
(6140377,'Camera','2026-11-14T15:08:41',NY,''),
(6140366,'Camera','2026-11-14T12:31:16',NY,''),
(6140700,'Camera','2026-11-14T16:04:37',NY,''),
# Japan
(19693257,'Japan','2026-11-17T20:02:51',SHIBUYA,''),
(5860950,'Japan','2026-11-17T20:14:10',SHIBUYA,'fav'),
(2067057,'Japan','2026-11-17T19:48:22',SHIBUYA,''),
(13015753,'Japan','2026-11-17T18:33:40',TOKYO,''),
(31710067,'Japan','2026-11-18T10:21:33',FUJI,'fav'),
(15829427,'Japan','2026-11-18T10:05:12',FUJI,''),
(31385052,'Japan','2026-11-18T09:44:56',FUJI,''),
(3408354,'Japan','2026-11-18T09:31:08',FUJI,''),
(30408208,'Japan','2026-11-22T16:12:44',FUSHIMI,'fav'),
(7526805,'Japan','2026-11-22T15:40:18',YASAKA,'fav'),
(11746362,'Japan','2026-11-22T15:22:07',YASAKA,''),
(3408348,'Japan','2026-11-21T14:48:30',NARA,'fav'),
(28298102,'Japan','2026-11-22T14:47:29',FUSHIMI,''),
(4098104,'Japan','2026-11-22T14:31:03',FUSHIMI,''),
(32660559,'Japan','2026-11-22T13:28:51',YASAKA,''),
(11746352,'Japan','2026-11-22T12:55:36',YASAKA,''),
(1717887,'Japan','2026-11-21T14:36:12',NARA,''),
(15845939,'Japan','2026-11-21T13:52:47',NARA,''),
(6249440,'Japan','2026-11-21T13:30:25',NARA,''),
(6249413,'Japan','2026-11-21T14:02:19',NARA,''),
(19701518,'Japan','2026-11-22T12:13:58',FUSHIMI,''),
# Birthday
(32333375,'Birthday','2026-10-17T18:42:30',HOME,'fav'),
(33038820,'Birthday','2026-10-17T18:42:21',HOME,''),
(33038819,'Birthday','2026-10-17T18:42:26',HOME,''),
(33038788,'Birthday','2026-10-17T18:40:02',HOME,''),
(5804907,'Birthday','2026-10-17T21:15:44',HOME,''),
(9543873,'Birthday','2026-05-23T12:20:10',HOME,''),
(9543840,'Birthday','2026-05-23T12:19:02',HOME,''),
# Safari
(28972656,'Safari','2026-09-09T07:12:08',MARA,'fav'),
(12004888,'Safari','2026-09-09T06:58:41',MARA,'fav'),
(28924821,'Safari','2026-09-09T07:20:33',MARA,''),
(28571447,'Safari','2026-09-09T16:05:10',MARA,''),
(30705114,'Safari','2026-09-09T10:31:12',MARA,''),
(30705110,'Safari','2026-09-09T10:31:20',MARA,''),
(17081253,'Safari','2026-09-10T09:14:55',NAKU,'fav'),
(1895046,'Safari','2026-09-10T09:40:02',NAKU,''),
(26924191,'Safari','2026-09-12T17:48:37',AMBO,''),
(26926276,'Safari','2026-09-12T17:10:29',AMBO,'fav'),
(6476604,'Safari','2026-09-12T11:22:51',AMBO,''),
(30844662,'Safari','2026-09-10T15:36:18',NAKU,''),
(34632496,'Safari','2026-09-10T15:02:44',NAKU,''),
(28838082,'Safari','2026-09-10T17:55:06',NAKU,''),
(38483161,'Safari','2026-09-09T07:33:27',MARA,''),
# Iceland
(5337743,'Iceland','2026-08-29T23:41:10',KIRK,'fav'),
(32154420,'Iceland','2026-08-29T23:55:48',KIRK,''),
(28708341,'Iceland','2026-08-29T21:12:30',KIRK,''),
(13041978,'Iceland','2026-08-27T18:20:11',DYR,'fav'),
(4344887,'Iceland','2026-08-27T18:04:52',DYR,''),
(13061629,'Iceland','2026-08-27T17:51:39',DYR,''),
(20871541,'Iceland','2026-08-27T20:26:03',VIK,''),
(29877236,'Iceland','2026-08-27T15:10:27',VIK,''),
(210186,'Iceland','2026-08-26T21:33:45',SELJA,'fav'),
(20458197,'Iceland','2026-08-26T17:15:08',SELJA,''),
(356831,'Iceland','2026-08-26T21:58:21',SELJA,''),
(18199063,'Iceland','2026-08-26T18:42:36',SELJA,''),
(3923277,'Iceland','2026-08-28T12:07:14',JOK,''),
(464345,'Iceland','2026-08-28T12:31:50',JOK,''),
(17737292,'Iceland','2026-08-28T13:02:05',JOK,''),
# Sri Lanka
(6324117,'Sri Lanka','2026-07-12T17:38:20',ELLAT,'fav'),
(6324267,'Sri Lanka','2026-07-12T10:14:09',ELLAT,'fav'),
(6324302,'Sri Lanka','2026-07-12T11:40:33',ELLA,''),
(6324292,'Sri Lanka','2026-07-12T11:40:21',ELLA,''),
(6324276,'Sri Lanka','2026-07-12T09:52:47',ELLAT,''),
(6324298,'Sri Lanka','2026-07-12T11:55:12',ELLA,''),
(6324261,'Sri Lanka','2026-07-12T10:30:58',ELLAT,''),
(6324161,'Sri Lanka','2026-07-13T07:05:41',HAPU,'fav'),
(6324416,'Sri Lanka','2026-07-13T07:48:26',HAPU,''),
(6324466,'Sri Lanka','2026-07-13T07:31:13',HAPU,''),
(31555892,'Sri Lanka','2026-07-11T10:22:37',ELLA,''),
(1658967,'Sri Lanka','2026-07-11T08:40:19',ELLA,'fav'),
(3233935,'Sri Lanka','2026-07-11T07:12:54',TEA,''),
(36847090,'Sri Lanka','2026-07-10T15:33:02',TEA,''),
(38974691,'Sri Lanka','2026-07-10T14:58:40',TEA,''),
(999068,'Sri Lanka','2026-07-08T08:16:25',SIGI,''),
(6045035,'Sri Lanka','2026-07-08T07:20:11',SIGI,''),
(321526,'Sri Lanka','2026-07-14T09:27:36',UDA,'fav'),
(7973780,'Sri Lanka','2026-07-14T09:58:14',UDA,''),
(5088808,'Sri Lanka','2026-07-16T10:45:07',DONDRA,''),
(40140869,'Sri Lanka','2026-07-18T18:36:52',COL,''),
# Beach days
(1005417,'Beach days','2026-07-16T16:12:30',MIRI,'fav'),
(11496553,'Beach days','2026-07-16T17:05:44',MIRI,''),
(3757141,'Beach days','2026-07-16T18:22:08',MIRI,''),
(16896344,'Beach days','2026-07-16T18:41:16',MIRI,''),
(24860707,'Beach days','2026-06-21T09:30:22',MONI,'fav'),
(11697753,'Beach days','2026-06-21T09:44:51',MONI,''),
(15734266,'Beach days','2026-06-21T10:02:37',MONI,''),
(30675902,'Beach days','2026-06-21T17:28:09',MONI,''),
(7553958,'Beach days','2026-06-21T18:16:55',MONI,''),
(2833394,'Beach days','2026-06-21T17:50:13',MONI,''),
(1509237,'Beach days','2026-06-21T18:30:40',MONI,''),
# Pets
(65006,'Pets','2026-10-04T10:18:21',HOME,'fav'),
(33381891,'Pets','2026-10-25T16:40:12',HOME,''),
(28409983,'Pets','2026-06-06T15:12:08',HOME,''),
(5759999,'Pets','2026-10-04T11:02:45',HOME,''),
(2071873,'Pets','2026-09-20T09:25:30',HOME,''),
(13436079,'Pets','2026-09-20T09:41:17',HOME,''),
(16187929,'Pets','2026-10-25T16:58:03',HOME,''),
(12173276,'Pets','2026-10-25T17:20:39',HOME,''),
(10361804,'Pets','2026-06-06T14:48:55',HOME,''),
# Food
(14831530,'Food','2026-10-31T13:10:26',COL,''),
(18467146,'Food','2026-10-31T13:02:14',HOME,'fav'),
(10810652,'Food','2026-10-11T12:45:38',COL,''),
(5710882,'Food','2026-10-11T09:20:57',HOME,''),
(30630942,'Food','2026-09-27T10:36:20',HOME,''),
(30359498,'Food','2026-09-27T08:55:49',HOME,''),
(17104944,'Food','2026-08-09T12:52:33',COL,''),
# Family
(8317676,'Family','2026-10-03T15:52:40',BOST,'fav'),
(8317701,'Family','2026-10-03T15:31:18',BOST,''),
(8317678,'Family','2026-10-03T15:10:05',BOST,''),
(8317682,'Family','2026-10-03T15:28:52',BOST,''),
(8317754,'Family','2026-10-03T15:40:27',BOST,''),
(32936560,'Family','2026-06-21T16:44:12',MONI,''),
]
# Where the faces are: left, top, right, bottom, as parts of the photo.
FACES = {
    6140651: [[0.2505, 0.5864, 0.3472, 0.7831], [0.3898, 0.4835, 0.4852, 0.6659], [0.4827, 0.6216, 0.5732, 0.7992]],
    6140663: [[0.3082, 0.4857, 0.4084, 0.6812], [0.3682, 0.289, 0.4636, 0.4913], [0.4825, 0.499, 0.5865, 0.6859]],
    6140410: [[0.2797, 0.0845, 0.3633, 0.2543], [0.4905, 0.269, 0.5696, 0.4286], [0.721, 0.0654, 0.8083, 0.2346]],
    6140394: [[0.0724, 0.0809, 0.1646, 0.2963], [0.55, 0.1178, 0.6403, 0.3004], [0.8536, 0.1691, 0.9391, 0.3718]],
    6140369: [[0.2316, 0.2024, 0.2839, 0.3118], [0.4798, 0.3452, 0.5304, 0.4353], [0.7134, 0.1783, 0.7709, 0.3054]],
    6140373: [[0.3969, 0.289, 0.4355, 0.3645], [0.5622, 0.3392, 0.6005, 0.4132], [0.7278, 0.2499, 0.7681, 0.3324]],
    6140430: [[0.3052, 0.2678, 0.354, 0.365], [0.5078, 0.2584, 0.5545, 0.3711]],
    6140377: [[0.2603, 0.2591, 0.3497, 0.4703], [0.6965, 0.4232, 0.7763, 0.597]],
    6140366: [[0.1447, 0.3196, 0.2031, 0.4585], [0.45, 0.2889, 0.5151, 0.4186], [0.7454, 0.261, 0.8076, 0.3976]],
    6140700: [[0.246, 0.2688, 0.3914, 0.5827], [0.579, 0.0706, 0.7088, 0.3541]],
    32333375: [[0.0, 0.0786, 0.063, 0.18], [0.1125, 0.0459, 0.2169, 0.1311], [0.2336, 0.1148, 0.3058, 0.1792], [0.265, 0.2589, 0.4198, 0.3933], [0.3959, 0.0619, 0.4843, 0.1409], [0.6108, 0.1162, 0.6801, 0.1864], [0.7166, 0.1504, 0.815, 0.2307]],
    33038820: [[-0.0008, 0.1999, 0.0669, 0.2634], [0.1815, 0.2363, 0.2857, 0.3303], [0.2908, 0.2379, 0.3686, 0.3109], [0.4293, 0.2078, 0.5277, 0.2946], [0.5538, 0.3688, 0.7217, 0.5244], [0.6109, 0.2484, 0.6929, 0.3167], [0.6356, 0.1621, 0.7073, 0.2243], [0.789, 0.1673, 0.8778, 0.2473]],
    33038819: [[0.0031, 0.0615, 0.118, 0.1831], [0.2983, 0.0355, 0.3946, 0.1297], [0.3054, 0.447, 0.4532, 0.5811], [0.4805, 0.0487, 0.5689, 0.124]],
    33038788: [[0.0174, 0.3996, 0.1057, 0.4755], [0.0886, 0.3916, 0.1447, 0.4574], [0.1035, 0.3471, 0.1664, 0.4013], [0.2293, 0.323, 0.2938, 0.3762], [0.2523, 0.3972, 0.3287, 0.4724], [0.3438, 0.4071, 0.416, 0.4663], [0.4016, 0.4216, 0.4579, 0.4822], [0.4681, 0.4524, 0.5686, 0.5411], [0.4727, 0.3588, 0.544, 0.4229], [0.62, 0.3797, 0.7099, 0.4608], [0.7723, 0.3468, 0.8651, 0.4292], [0.9338, 0.32, 1.0031, 0.3865]],
    6324117: [[0.258, 0.0548, 0.2987, 0.1221], [0.4896, 0.2948, 0.576, 0.4522], [0.5325, 0.4, 0.6128, 0.5606]],
    6324267: [[0.3116, 0.2015, 0.4826, 0.3385], [0.4295, 0.3598, 0.7175, 0.6219]],
    6324302: [[0.5452, 0.2573, 0.6282, 0.442], [0.5831, 0.4345, 0.6573, 0.6235]],
    6324292: [[0.5761, 0.3764, 0.6954, 0.4772], [0.6372, 0.4777, 0.7515, 0.5857]],
    6324276: [[0.1759, 0.3922, 0.2794, 0.4912], [0.5253, 0.2333, 0.6388, 0.3432]],
    6324298: [[0.4101, 0.3166, 0.4901, 0.4716]],
    6324161: [[0.3243, 0.2802, 0.4676, 0.5262], [0.5702, 0.3821, 0.6913, 0.6377]],
    6324416: [[0.1355, 0.0611, 0.4125, 0.265], [0.5816, 0.1523, 0.778, 0.348]],
    6324466: [[0.2184, 0.3806, 0.3228, 0.4803], [0.4184, 0.3805, 0.5394, 0.4687]],
    8317676: [[0.17, 0.219, 0.4853, 0.5214], [0.4991, 0.3061, 0.7831, 0.5607]],
    8317701: [[0.2962, 0.2023, 0.4233, 0.4648], [0.417, 0.5368, 0.5221, 0.7284], [0.482, 0.2252, 0.6017, 0.4727]],
    8317678: [[0.3777, 0.4211, 0.4942, 0.6688], [0.5055, 0.0612, 0.6195, 0.2853]],
    8317682: [[0.3163, 0.1561, 0.4368, 0.4291], [0.5568, 0.2849, 0.6781, 0.5228]],
    8317754: [[0.4289, 0.1249, 0.5155, 0.2825], [0.4441, 0.5559, 0.5575, 0.7906], [0.5146, 0.1926, 0.597, 0.3597]],
}
# Which of them is who.
WHO={6140651:{0:'nad',1:'sam',2:'noa'},6140663:{0:'nad',1:'sam',2:'noa'},6140410:{0:'sam',1:'nad',2:'noa'},6140394:{1:'nad'},6140369:{0:'noa',1:'nad'},6140373:{0:'noa',1:'nad',2:'sam'},
 6140430:{0:'noa',1:'sam'},6140377:{1:'nad'},6140366:{1:'nad'},6140700:{1:'noa'},32333375:{3:'emm'},33038820:{4:'emm'},33038819:{2:'emm'},33038788:{7:'emm'},
 6324117:{1:'leo',2:'cla'},6324267:{0:'leo',1:'cla'},6324302:{0:'leo',1:'cla'},6324292:{0:'leo',1:'cla'},6324276:{0:'cla'},6324298:{0:'leo'},6324161:{0:'leo',1:'cla'},6324416:{0:'leo',1:'cla'},6324466:{0:'cla'},
 8317676:{0:'gpa',1:'gma'},8317701:{0:'gpa',2:'gma'},8317678:{0:'gma',1:'gpa'},8317682:{0:'gpa',1:'gma'},8317754:{1:'gpa'}}
# The photo that stands for somebody in People.
BEST={('nad',6140410),('sam',6140410),('noa',6140410),('cla',6324267),('leo',6324161),('gpa',8317676),('gma',8317678),('emm',33038788)}
PORTRAIT={17157850,29134570,8317676,6324267,13041978,28972656,11746362,33381891,8317701}; SELFIE={6140651,6140663,6324117,6324302,6324292}
MOTION={11697753,24860707,20458197,30705114,321526}; VIDEO={15734266:12,16896344:21,29877236:9,7973780:34,7553958:17}
# Shown in the size of the screen, so they come larger.
BIG={28972656,1658967,7526805}
LIGHT=[(50,Q(1,500)),(64,Q(1,320)),(80,Q(1,250)),(100,Q(1,160)),(160,Q(1,120)),(25,Q(1,1200))]


def get(i):
    to = RAW / f"{i}.jpg"
    if not to.exists():
        size = "auto=compress&cs=tinysrgb&w=1800&h=1800&fit=max" if i not in BIG else "auto=compress&cs=tinysrgb&w=4080&h=4080&fit=max"
        ask = urllib.request.Request(f"https://images.pexels.com/photos/{i}/pexels-photo-{i}.jpeg?{size}", headers={"User-Agent": "gallery-page-photos"})
        with urllib.request.urlopen(ask, timeout=60) as a:
            data = a.read()
        to.write_bytes(data)


RAW.mkdir(parents=True, exist_ok=True)
OUT.mkdir(parents=True, exist_ok=True)
for old in OUT.glob("PXL_*.jpg"):
    old.unlink()
with ThreadPoolExecutor(6) as pool:
    list(pool.map(get, [p[0] for p in PHOTOS]))
name, photos = {}, []


def add(i,album,when,at,fav,im=None,extra='',video=None):
    d=datetime.fromisoformat(when); ms=int(hashlib.md5(f'{i}{extra}'.encode()).hexdigest(),16)%1000
    word=extra or ('.PORTRAIT' if i in PORTRAIT else '.MP' if i in MOTION else '')
    f=f'PXL_{d:%Y%m%d_%H%M%S}{ms:03d}{word}.jpg'.replace('~1','').replace('~2','')
    im=im or Image.open(RAW/f'{i}.jpg').convert('RGB')
    e=Image.Exif(); e[271]='Google'; e[272]='Pixel 7 Pro'; iso,t=LIGHT[ms%6]
    if d.hour>18 or d.hour<6: iso,t=800,Q(1,15)
    x=e.get_ifd(0x8769); x[33437]=Q(185,100) if i not in SELFIE else Q(22,10); x[33434]=t; x[34855]=iso; x[37386]=Q(681,100) if i not in SELFIE else Q(274,100); x[41989]=24 if i not in SELFIE else 21
    x[42036]='Pixel 7 Pro front camera 2.74mm f/2.2' if i in SELFIE else 'Pixel 7 Pro back camera 6.81mm f/1.85'; x[36867]=f'{d:%Y:%m:%d %H:%M:%S}'
    im.save(OUT/f,quality=92,exif=e)
    p=dict(file=f,album=('DCIM/' if album=='Camera' else 'Pictures/')+album,date=when,at=list(at),fav=bool(fav))
    if i in WHO and not extra: p['faces']=[[w,*FACES[i][k],.95 if (w,i) in BEST else .5] for k,w in WHO[i].items()]
    if video: p['video']=video
    name.setdefault(i,f); photos.append(p)
for i,a,w,at,fav in PHOTOS: add(i,a,w,at,fav,video=VIDEO.get(i))

# Panoramas are strips out of a photo.
def wide(i,album,when,at,top,ratio=2.9):
    im=Image.open(RAW/f'{i}.jpg').convert('RGB'); h=round(im.width/ratio); y=round((im.height-h)*top); add(i,album,when,at,'',im.crop((0,y,im.width,y+h)),'.PANO')
wide(464345,'Iceland','2026-08-28T12:40:33',JOK,.45); wide(36847090,'Sri Lanka','2026-07-10T15:36:44',TEA,.45); wide(26924191,'Safari','2026-09-12T17:52:10',(-2.6527,37.2606),.4)

# Similar shots, for Clean up: the same photo a few times, each cut a little differently.
def burst(i,n):
    _,a,w,at,_=next(p for p in PHOTOS if p[0]==i); im=Image.open(RAW/f'{i}.jpg').convert('RGB'); W,H=im.size
    for k in range(1,n):
        m=.012*k; box=(round(W*m*1.6),round(H*m),round(W*(1-m*.4)),round(H*(1-m))); add(i,a,(datetime.fromisoformat(w)-D.timedelta(seconds=2*k)).isoformat(),at,'',im.crop(box),f'~{k}')
for i,n in ((28409983,3),(6324302,3),(13041978,3),(24860707,2),(12004888,2)): burst(i,n)
P='Pictures/'
# This number puts the train, two people and the puffin first under Moments.
DICE=563484576774542407
show=dict(open=name[28972656],album='Japan',cover='Japan',details=name[28972656],backup=['DCIM/Camera',P+'Japan',P+'Family',P+'Sri Lanka'],private=[P+'Family',P+'Birthday',P+'Pets'],
 group=['Iceland','Japan','Sri Lanka'],groupName='Trips',turn=name[30408208],names=name[6324267],name='Clara',map=name[30408208],world=[30,60,1.2],search=['Nadia','Kyoto'],moveFrom='Camera',moveTo='Pets',move=[3],lock='Family',dice=DICE,hint='Pinch in or out')
covers={'DCIM/Camera':6140410,P+'Japan':30408208,P+'Sri Lanka':1658967,P+'Safari':28972656,P+'Iceland':210186,P+'Pets':33381891,P+'Food':18467146,P+'Family':8317676,P+'Birthday':32333375,P+'Beach days':1005417}
plan=dict(albums=['DCIM/Camera']+[P+x for x in ('Japan','Safari','Sri Lanka','Iceland','Pets','Family','Food','Birthday','Beach days')],
 people=[['nad','Nadia','Cole'],['sam','Sam','Carter'],['noa','Noah','Weber'],['cla','Clara','Reyes'],['leo','Leo','Martin'],['emm','Emma','Lind'],['gma','Grandma',''],['gpa','Grandpa','']],
 covers={k:name[v] for k,v in covers.items()},photos=photos,show=show)
json.dump(plan,open(OUT/'page.json','w'),indent=1)
print(len(photos),'photos',sum(f.stat().st_size for f in OUT.iterdir())//10**6,'MB')
