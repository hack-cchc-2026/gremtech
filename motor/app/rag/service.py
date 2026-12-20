from pathlib import Path

from .chunking import generar_chunks
from .config import RagConfig
from .embeddings import EmbeddingProvider, crear_provider
from .extraction import extraer_pdf
from .store import RagStore


class RagService:
    def __init__(self, config: RagConfig | None = None, provider: EmbeddingProvider | None = None):
        self.config = config or RagConfig.from_env()
        self.provider = provider or crear_provider(
            self.config.embedding_provider,
            self.config.embedding_model,
            self.config.embedding_dimension,
        )
        self.store = RagStore(self.config)

    def inicializar_base(self) -> None:
        self.store.inicializar()

    def ingestar(self, corpus_dir: str | None = None) -> dict:
        directorio = Path(corpus_dir or self.config.corpus_dir or "")
        if not directorio.is_dir():
            raise FileNotFoundError(
                f"No existe RAG_CORPUS_DIR o el directorio no es válido: {directorio}"
            )
        self.store.inicializar()

        procesados = 0
        omitidos = 0
        fallidos: list[dict] = []
        insertados = 0
        reutilizados = 0
        vistos_hash: set[str] = set()

        for ruta in sorted(directorio.rglob("*.pdf")):
            try:
                documento = extraer_pdf(ruta)
            except Exception as exc:
                fallidos.append({"documento": ruta.name, "error": str(exc)})
                continue
            if documento.documento_hash in vistos_hash:
                omitidos += 1
                continue
            vistos_hash.add(documento.documento_hash)
            if not documento.paginas:
                fallidos.append({"documento": ruta.name, "error": "No se pudo extraer texto legible"})
                continue
            chunks = generar_chunks(
                documento,
                tamano=self.config.chunk_size,
                solapamiento=self.config.chunk_overlap,
            )
            if not chunks:
                fallidos.append({"documento": ruta.name, "error": "El documento no produjo fragmentos"})
                continue
            if self.store.documento_ya_procesado(
                documento.documento_hash,
                self.provider.model_name(),
            ):
                self.store.actualizar_metadatos_documento(documento)
                omitidos += 1
                continue
            embeddings = self.provider.generar([chunk.texto for chunk in chunks])
            if len(embeddings) != len(chunks):
                raise RuntimeError("La cantidad de embeddings no coincide con la cantidad de fragmentos")
            nuevos, viejos = self.store.guardar_documento_chunks(
                documento,
                chunks,
                embeddings,
                self.provider.model_name(),
            )
            insertados += nuevos
            reutilizados += viejos
            procesados += 1

        return {
            "documentos_procesados": procesados,
            "documentos_omitidos_duplicados": omitidos,
            "fragmentos_insertados": insertados,
            "fragmentos_reutilizados": reutilizados,
            "documentos_con_error": fallidos,
        }

    def buscar(
        self,
        consulta: str,
        limite: int | None = None,
        tematica: str | None = None,
        tipo_documento: str | None = None,
    ) -> dict:
        consulta = consulta.strip()
        if not consulta:
            raise ValueError("consulta no puede estar vacía")
        limite_seguro = max(1, min(limite or self.config.search_limit, 20))
        query_embedding = self.provider.generar([consulta])[0]
        resultados = self.store.buscar(
            embedding=query_embedding,
            limite=limite_seguro,
            tematica=tematica,
            tipo_documento=tipo_documento,
            threshold=self.config.distance_threshold,
        )
        evidencia = bool(resultados)
        return {
            "evidencia_suficiente": evidencia,
            "consulta": consulta,
            "fragmentos": resultados,
            "mensaje": (
                "Se encontraron fuentes verificables."
                if evidencia
                else "No se encontró información documental suficiente para esta consulta."
            ),
        }
