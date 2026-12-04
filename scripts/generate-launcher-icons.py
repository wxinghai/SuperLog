"""Generate Star Log launcher assets from the supplied star-cat artwork (requires Pillow)."""
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
BRAND = ROOT / 'docs' / 'branding'
RES = ROOT / 'app' / 'src' / 'main' / 'res'
LANCZOS = Image.Resampling.LANCZOS


def rounded_alpha(size, radius):
    scale = 4
    mask = Image.new('L', (size * scale, size * scale), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (0, 0, size * scale - 1, size * scale - 1),
        radius=radius * scale,
        fill=255,
    )
    return mask.resize((size, size), LANCZOS)


def round_icon(icon, size):
    tile = icon.resize((size, size), LANCZOS)
    tile.putalpha(ImageChops.multiply(tile.getchannel('A'), rounded_alpha(size, size // 2)))
    return tile


def main():
    source = Image.open(BRAND / 'star-cat-source.png').convert('RGB')
    icon = source.resize((1024, 1024), LANCZOS).convert('RGBA')
    icon.putalpha(rounded_alpha(1024, 235))
    icon.save(BRAND / 'star-cat-icon-1024.png', optimize=True)

    art = Image.new('RGBA', (432, 432))
    art.alpha_composite(icon.resize((288, 288), LANCZOS), (72, 72))
    drawable = RES / 'drawable-xxxhdpi'
    drawable.mkdir(exist_ok=True)
    art.save(drawable / 'ic_launcher_art.webp', lossless=True)

    for density, size in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96),
                          ('xxhdpi', 144), ('xxxhdpi', 192)]:
        target = RES / ('mipmap-' + density)
        target.mkdir(exist_ok=True)
        square = icon.resize((size, size), LANCZOS)
        square.save(target / 'ic_launcher.webp', lossless=True)
        round_icon(icon, size).save(target / 'ic_launcher_round.webp', lossless=True)

    preview = Image.new('RGB', (1080, 520), '#242632')
    draw = ImageDraw.Draw(preview)
    try:
        font = ImageFont.truetype('C:/Windows/Fonts/arial.ttf', 22)
        small = ImageFont.truetype('C:/Windows/Fonts/arial.ttf', 18)
    except OSError:
        font = small = ImageFont.load_default()
    for x, shape in [(40, 'rounded'), (400, 'circle')]:
        tile = icon.resize((280, 280), LANCZOS) if shape == 'rounded' else round_icon(icon, 280)
        preview.paste(tile, (x, 45), tile)
        title = 'Rounded square' if shape == 'rounded' else 'Circle'
        draw.text((x, 345), title, fill='white', font=font)
    for index, size in enumerate([48, 72, 96]):
        tile = round_icon(icon, size)
        preview.paste(tile, (775, 48 + index * 135), tile)
        draw.text((890, 60 + index * 135), f'{size}px', fill='white', font=small)
    draw.text((40, 465), 'Star Log / Launcher icon preview', fill='#BFC4D9', font=font)
    preview.save(BRAND / 'launcher-preview.png')
    print('Generated transparent rounded artwork, adaptive foreground, legacy icons and preview.')


if __name__ == '__main__':
    main()
