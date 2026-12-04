# Star Log 图标

本目录保存用户提供的 Star 猫图及生成后的应用图标资源。

- `star-cat-source.png`：用户提供的原图。
- `star-cat-icon-1024.png`：用于设计检查的 1024px 圆角图标母版，圆角外透明。
- `launcher-preview.png`：圆角方形、圆形及小尺寸图标预览。

## 生成

依赖 Python 3 与 Pillow。从项目根目录运行：

```text
python scripts/generate-launcher-icons.py
```

脚本保留原图主体、颜色和底板，只将圆角外的黑色区域透明化。自适应图标使用深蓝纯色背景，将原画置于 108dp 前景图层中央的 72dp 可见区域内，启动器负责圆形或圆角裁切。脚本同时生成 mdpi 到 xxxhdpi 的旧版普通和圆形图标。

## 验证

```text
.\gradlew.bat :app:assembleDebug :app:lintDebug --max-workers=2
```
