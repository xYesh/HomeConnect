#!/usr/bin/env python3
"""Regenerate HomeConnect's Android launcher icons from icon-source.png.

House style (same as the homelab PWA icons): circular badge, black everywhere outside
the ring — the ring sits flush against the launcher mask edge, never a coloured rim.

Outputs:
  mipmap-*/ic_launcher_foreground.png  108dp adaptive foreground (transparent outside,
                                       badge at 70dp so the ring meets circle/squircle masks)
  mipmap-*/ic_launcher.png             legacy 48dp square (black canvas, 0.94 badge)
  mipmap-*/ic_launcher_round.png       legacy round (same render, launcher masks it)

Run from anywhere: python3 scripts/make_app_icons.py
"""

from pathlib import Path

from PIL import Image, ImageDraw

LANCZOS = getattr(Image, "Resampling", Image).LANCZOS

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "icon-source.png"
RES = ROOT / "app/src/main/res"

# Badge geometry measured on the 1024x1024 source (outer edge of the black ring):
# dark-ring bbox = 102..921 -> centre (511.5, 511.5), radius 409.5, +1.5 px for the
# anti-aliased edge so no navy halo survives the circular crop.
CX, CY, R = 511.5, 511.5, 411.0

# Badge diameter as a share of the 108dp adaptive canvas: 70dp keeps the ring flush with
# the 72dp visible mask and leaves the launcher's corner masking black.
ADAPTIVE_FRACTION = 70 / 108
LEGACY_FRACTION = 0.94

DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}


def badge_rgba(emblem_px: int) -> Image.Image:
    """The circular emblem at emblem_px diameter, transparent outside the ring."""
    src = Image.open(SRC).convert("RGB")
    box = (round(CX - R), round(CY - R), round(CX + R), round(CY + R))
    crop = src.crop(box)
    big = emblem_px * 2  # supersample so the circle edge stays anti-aliased
    crop = crop.resize((big, big), LANCZOS)
    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, big - 1, big - 1), fill=255)
    out = crop.convert("RGBA")
    out.putalpha(mask)
    return out.resize((emblem_px, emblem_px), LANCZOS)


def legacy_icon(px: int) -> Image.Image:
    img = Image.new("RGBA", (px, px), (0, 0, 0, 255))
    emblem_px = round(px * LEGACY_FRACTION)
    img.alpha_composite(badge_rgba(emblem_px), ((px - emblem_px) // 2, (px - emblem_px) // 2))
    return img.convert("RGB")


def main() -> None:
    for name, scale in DENSITIES.items():
        folder = RES / f"mipmap-{name}"
        fg_px = round(108 * scale)
        emblem_px = round(fg_px * ADAPTIVE_FRACTION)
        fg = Image.new("RGBA", (fg_px, fg_px), (0, 0, 0, 0))
        fg.alpha_composite(badge_rgba(emblem_px), ((fg_px - emblem_px) // 2, (fg_px - emblem_px) // 2))
        fg.save(folder / "ic_launcher_foreground.png")

        legacy = legacy_icon(round(48 * scale))
        legacy.save(folder / "ic_launcher.png")
        legacy.save(folder / "ic_launcher_round.png")
        print(f"{name}: foreground {fg.size} legacy {legacy.size}")


if __name__ == "__main__":
    main()
