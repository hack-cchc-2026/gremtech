"""Dispositivo de inferencia: PyTorch (.pt) o OpenVINO (carpeta `*_openvino_model`)."""

from __future__ import annotations

from pathlib import Path

OPCIONES = ("auto", "cpu", "intel:gpu")


def es_openvino(ruta) -> bool:
    ruta = Path(ruta)
    return ruta.is_dir() and any(ruta.glob("*.xml"))


def _hay_gpu_intel() -> bool:
    try:
        import openvino as ov

        return any(d == "GPU" or d.startswith("GPU.") for d in ov.Core().available_devices)
    except Exception:
        return False


def resolver(dispositivo: str, modelo) -> tuple[str, bool]:
    """Devuelve (device para ultralytics, usa CUDA).

    - .pt: `auto` usa CUDA si hay y si no la CPU; `intel:gpu` no aplica a PyTorch y falla claro.
    - OpenVINO: `auto` usa la GPU Intel si OpenVINO la ve y si no la CPU; `intel:gpu` la exige.
      ultralytics nombra la GPU Intel `xpu`.
    """
    if dispositivo not in OPCIONES:
        raise ValueError(f"dispositivo {dispositivo!r}: usa {', '.join(OPCIONES)}")
    if es_openvino(modelo):
        if dispositivo == "intel:gpu" or (dispositivo == "auto" and _hay_gpu_intel()):
            if not _hay_gpu_intel():
                raise RuntimeError("OpenVINO no ve una GPU Intel; usa --dispositivo cpu")
            return "xpu", False
        return "cpu", False
    if dispositivo == "intel:gpu":
        raise ValueError("intel:gpu solo funciona con un modelo OpenVINO (carpeta *_openvino_model)")
    import torch

    if dispositivo == "auto" and torch.cuda.is_available():
        return "cuda:0", True
    return "cpu", False
