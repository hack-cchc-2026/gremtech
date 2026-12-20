import logging
import os
from typing import Protocol


class EmbeddingProvider(Protocol):
    dimension: int

    def model_name(self) -> str: ...

    def generar(self, textos: list[str]) -> list[list[float]]: ...


class SentenceTransformerProvider:
    def __init__(self, model_name: str, dimension: int):
        self.name = model_name
        self.dimension = dimension
        try:
            from sentence_transformers import SentenceTransformer
        except ImportError as exc:
            raise RuntimeError("sentence-transformers no está instalado") from exc
        self.modelo = SentenceTransformer(model_name)
        prueba = self.generar(["prueba"])
        real_dimension = len(prueba[0])
        if real_dimension != dimension:
            raise RuntimeError(
                f"Dimensión inesperada: modelo={real_dimension}, configurada={dimension}"
            )

    def model_name(self) -> str:
        return self.name

    def generar(self, textos: list[str]) -> list[list[float]]:
        if not textos:
            return []
        vectores = self.modelo.encode(
            textos,
            normalize_embeddings=True,
            show_progress_bar=False,
        )
        return vectores.tolist()


class OpenAICompatibleProvider:
    def __init__(self, model_name: str, dimension: int):
        self.name = model_name
        self.dimension = dimension
        self.api_key = os.getenv("RAG_EMBEDDING_API_KEY")
        self.base_url = os.getenv("RAG_EMBEDDING_BASE_URL", "https://api.openai.com/v1")
        if not self.api_key:
            raise RuntimeError("RAG_EMBEDDING_API_KEY es obligatorio para el proveedor OpenAI")

    def model_name(self) -> str:
        return self.name

    def generar(self, textos: list[str]) -> list[list[float]]:
        if not textos:
            return []
        import httpx
        respuesta = httpx.post(
            f"{self.base_url.rstrip('/')}/embeddings",
            headers={"Authorization": f"Bearer {self.api_key}"},
            json={"model": self.name, "input": textos, "encoding_format": "float"},
            timeout=60,
        )
        respuesta.raise_for_status()
        datos = respuesta.json()["data"]
        datos.sort(key=lambda item: item["index"])
        vectores = [item["embedding"] for item in datos]
        if any(len(vector) != self.dimension for vector in vectores):
            raise RuntimeError("Los embeddings recibidos no tienen la dimensión configurada")
        return vectores


def crear_provider(
    provider: str,
    model_name: str,
    dimension: int,
) -> EmbeddingProvider:
    if provider in {"", "desactivado", "off", "none"}:
        raise RuntimeError("RAG desactivado (RAG_EMBEDDING_PROVIDER=desactivado)")
    if provider == "sentence_transformers":
        return SentenceTransformerProvider(model_name, dimension)
    if provider in {"openai", "openai_compatible"}:
        return OpenAICompatibleProvider(model_name, dimension)
    raise ValueError(f"Proveedor de embeddings no soportado: {provider}")
