"""Clean-up for scanned (raster) pages before OMR: render at 300+ DPI, denoise, deskew,
dewarp and adaptive-threshold with OpenCV.

Born-digital (vector) pages skip all of this: Audiveris renders those itself and they're
already perfectly straight and clean, so preprocessing could only hurt them.
"""
from __future__ import annotations

import numpy as np
import cv2


def render_page(page, dpi: int = 300) -> np.ndarray:
    """Grayscale render of a PyMuPDF page."""
    pix = page.get_pixmap(dpi=dpi, colorspace="gray", alpha=False)
    return np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width).copy()


def denoise(gray: np.ndarray) -> np.ndarray:
    # Non-local means keeps thin staff lines and stems far better than a median blur.
    return cv2.fastNlMeansDenoising(gray, None, h=12, templateWindowSize=7, searchWindowSize=21)


def _ink(gray: np.ndarray) -> np.ndarray:
    """Rough binary ink mask (ink = 255) used for measuring skew and warp."""
    return cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY_INV | cv2.THRESH_OTSU)[1]


def estimate_skew(gray: np.ndarray, max_deg: float = 5.0) -> float:
    """Angle (degrees) that makes staff lines horizontal: the rotation whose horizontal
    projection profile is sharpest. Staff lines dominate the profile, so this is robust."""
    ink = _ink(gray)
    small = cv2.resize(ink, None, fx=0.5, fy=0.5, interpolation=cv2.INTER_AREA)
    h, w = small.shape
    centre = (w / 2, h / 2)

    def sharpness(angle):
        m = cv2.getRotationMatrix2D(centre, angle, 1.0)
        rot = cv2.warpAffine(small, m, (w, h), flags=cv2.INTER_NEAREST)
        prof = rot.sum(axis=1, dtype=np.float64)
        return float(np.sum(np.diff(prof) ** 2))

    best = 0.0
    for step, span in ((0.5, max_deg), (0.1, 0.5), (0.02, 0.1)):
        candidates = np.arange(best - span, best + span + 1e-9, step)
        best = max(candidates, key=sharpness)
    return float(best)


def rotate(gray: np.ndarray, angle: float) -> np.ndarray:
    if abs(angle) < 0.01: return gray
    h, w = gray.shape
    m = cv2.getRotationMatrix2D((w / 2, h / 2), angle, 1.0)
    return cv2.warpAffine(gray, m, (w, h), flags=cv2.INTER_CUBIC, borderValue=255)


def dewarp(gray: np.ndarray, strips: int = 16) -> np.ndarray:
    """Straightens staff lines that bow across the page (book curvature near the spine,
    a phone photo of a page that wasn't flat).

    The page is cut into vertical strips. Each strip's horizontal ink profile is lined up
    with the middle strip's by cross-correlation, giving a vertical offset per strip; a
    smooth quadratic through those offsets becomes a per-column shift applied with remap.
    A flat page gives offsets near zero and is left alone.
    """
    h, w = gray.shape
    ink = _ink(gray).astype(np.float32)
    edges = np.linspace(0, w, strips + 1).astype(int)
    profiles = [ink[:, edges[i]:edges[i + 1]].sum(axis=1) for i in range(strips)]
    ref = profiles[strips // 2]
    ref = ref - ref.mean()
    max_shift = h // 40
    xs, shifts = [], []
    for i, p in enumerate(profiles):
        p = p - p.mean()
        if np.abs(p).sum() < 1e-3: continue
        corr = np.correlate(p, ref, mode="full")
        mid = len(ref) - 1
        window = corr[mid - max_shift: mid + max_shift + 1]
        shifts.append(int(np.argmax(window)) - max_shift)
        xs.append((edges[i] + edges[i + 1]) / 2)
    if len(xs) < 4 or max(abs(s) for s in shifts) <= 1:
        return gray
    coeffs = np.polyfit(xs, shifts, 2)
    col_shift = np.polyval(coeffs, np.arange(w)).astype(np.float32)
    map_x = np.tile(np.arange(w, dtype=np.float32), (h, 1))
    map_y = np.arange(h, dtype=np.float32)[:, None] + col_shift[None, :]
    return cv2.remap(gray, map_x, map_y, interpolation=cv2.INTER_CUBIC, borderValue=255)


def binarize(gray: np.ndarray) -> np.ndarray:
    """Adaptive threshold copes with uneven lighting and yellowed paper. The block size
    scales with resolution (about two staff spaces at 300 DPI)."""
    block = max(15, (gray.shape[1] // 60) | 1)
    return cv2.adaptiveThreshold(gray, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C,
                                 cv2.THRESH_BINARY, block, 15)


def preprocess_page(page, dpi: int = 300) -> tuple[np.ndarray, dict]:
    gray = render_page(page, dpi)
    gray = denoise(gray)
    angle = estimate_skew(gray)
    gray = rotate(gray, angle)
    gray = dewarp(gray)
    out = binarize(gray)
    return out, {"dpi": dpi, "deskewDegrees": round(angle, 2)}


def encode_png(img: np.ndarray) -> bytes:
    ok, buf = cv2.imencode(".png", img)
    if not ok: raise RuntimeError("PNG encoding failed")
    return buf.tobytes()
