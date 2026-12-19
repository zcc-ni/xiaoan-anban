# 小安《共振》90 秒路演版制作工程

打开 film.mp4 查看交付版。check.jpg 是关键画面，review.jpg 是从交付版每五秒抽取的画面。此工程通过 Python 脚本合成，不含剪映或 Premiere 时间线。

## Windows 重建

完整解压后，在工程文件夹打开终端。使用 Python 3.12 或更新版本及 Pillow。需要支持 libx264 和 AAC 的 FFmpeg，可把 ffmpeg.exe 放在 film.py 旁边，或使用系统 PATH。也可将 FFMPEG 环境变量设为可执行文件的完整路径。本机兼容原有 EVCapture 安装。字体使用 Windows 的 msyh.ttc、msyhbd.ttc、Dengl.ttf 和 bahnschrift.ttf。

```powershell
python -m pip install -r requirements.txt
python film.py preview
python film.py
```

本机也可以双击 render.cmd 生成预览及成片。每次运行覆盖 output 下的同名结果，根目录交付版保留。输出为 2560×640、24 fps、H.264 和 AAC 立体声。

## 修改位置

| 时间 | 内容 | 文件或函数 |
| --- | --- | --- |
| 0–22 秒 | 片名、数据和提问 | film.py 的 frame |
| 22–42 秒 | 三个家庭依次开门 | homes.png、door、quotes |
| 42–46.5 秒 | 小安出场 | mascot.png、logo |
| 46.5–70.5 秒 | 三段手机演示 | product、phone |
| 70.5–82 秒 | 家庭结局 | ending.png、frame |
| 82–90 秒 | 品牌落版 | frame |

两张家庭场景均为 1536×1024 三联画，每列宽 512 像素。小安使用透明 PNG。配乐 music.mp3 为《Convergence of Motifs》，脚本末尾 audio 控制原速播放、4 秒入点和第 20–22 秒的停顿。人物为静帧，字幕、门、声波及手机界面由脚本绘制。

开场数字来源为[第 56 次 CNNIC 报告相关报道](https://dzswgf.mofcom.gov.cn/news/43/2025/7/1753076468364.html)。
