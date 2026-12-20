from contextlib import contextmanager
from datetime import datetime, timezone
from typing import Iterator

import psycopg
from pgvector.psycopg import register_vector
from psycopg.types.json import Jsonb

from .config import RagConfig


class RagStore:
    def __init__(self, config: RagConfig):
        self.config = config

    def dsn(self) -> str:
        return (
            f"host={self.config.db_host} port={self.config.db_port} "
            f"dbname={self.config.db_name} user={self.config.db_user} "
            f"password={self.config.db_password}"
        )

    @contextmanager
    def conexion(self) -> Iterator[psycopg.Connection]:
        with psycopg.connect(self.dsn(), autocommit=False) as conn:
            register_vector(conn)
            yield conn

    def inicializar(self) -> None:
        dimension = self.config.embedding_dimension
        with self.conexion() as conn:
            with conn.cursor() as cur:
                cur.execute("CREATE EXTENSION IF NOT EXISTS vector")
                cur.execute(f"""
                    CREATE TABLE IF NOT EXISTS rag_documentos (
                        documento_hash TEXT PRIMARY KEY,
                        nombre TEXT NOT NULL,
                        procedencia TEXT NOT NULL,
                        institution_emisora TEXT,
                        tipo_documento TEXT,
                        tematica TEXT,
                        anio TEXT,
                        embedding_modelo TEXT NOT NULL,
                        embedding_dimension INTEGER NOT NULL,
                        procesado_ts TIMESTAMPTZ NOT NULL
                    )
                """)
                cur.execute(f"""
                    CREATE TABLE IF NOT EXISTS rag_fragmentos (
                        id TEXT PRIMARY KEY,
                        documento_hash TEXT NOT NULL REFERENCES rag_documentos(documento_hash) ON DELETE CASCADE,
                        nombre_documento TEXT NOT NULL,
                        texto TEXT NOT NULL,
                        embedding vector({dimension}),
                        institution_emisora TEXT,
                        tipo_documento TEXT,
                        tematica TEXT,
                        anio TEXT,
                        pagina_desde INTEGER,
                        pagina_hasta INTEGER,
                        metadatos JSONB NOT NULL DEFAULT '{{}}'::jsonb,
                        procesado_ts TIMESTAMPTZ NOT NULL,
                        UNIQUE (documento_hash, id)
                    )
                """)
                cur.execute("""
                    SELECT atttypmod
                    FROM pg_attribute
                    WHERE attrelid = 'rag_fragmentos'::regclass
                      AND attname = 'embedding'
                      AND NOT attisdropped
                """)
                fila_dimension = cur.fetchone()
                if fila_dimension is not None:
                    dimension_existente = int(fila_dimension[0])
                    if dimension_existente != dimension:
                        raise RuntimeError(
                            "La dimensión vectorial existente no coincide con "
                            f"RAG_EMBEDDING_DIMENSION: existente={dimension_existente}, "
                            f"configurada={dimension}"
                        )
                cur.execute("""
                    CREATE INDEX IF NOT EXISTS rag_fragmentos_tematica_idx
                    ON rag_fragmentos (tematica)
                """)
                cur.execute("""
                    CREATE INDEX IF NOT EXISTS rag_fragmentos_tipo_idx
                    ON rag_fragmentos (tipo_documento)
                """)
            conn.commit()

    def guardar_documento_chunks(
        self,
        documento,
        chunks,
        embeddings: list[list[float]],
        embedding_modelo: str,
    ) -> tuple[int, int]:
        now = datetime.now(timezone.utc)
        insertados = 0
        reused = 0
        with self.conexion() as conn:
            with conn.cursor() as cur:
                cur.execute("""
                    INSERT INTO rag_documentos (
                        documento_hash, nombre, procedencia, institution_emisora,
                        tipo_documento, tematica, anio, embedding_modelo,
                        embedding_dimension, procesado_ts
                    ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                    ON CONFLICT (documento_hash) DO UPDATE SET
                        nombre=EXCLUDED.nombre,
                        procedencia=EXCLUDED.procedencia,
                        institution_emisora=EXCLUDED.institution_emisora,
                        tipo_documento=EXCLUDED.tipo_documento,
                        tematica=EXCLUDED.tematica,
                        anio=EXCLUDED.anio,
                        embedding_modelo=EXCLUDED.embedding_modelo,
                        embedding_dimension=EXCLUDED.embedding_dimension,
                        procesado_ts=EXCLUDED.procesado_ts
                """, (
                    documento.documento_hash, documento.nombre, documento.procedencia,
                    documento.institution_emisora, documento.tipo_documento,
                    documento.tematica, documento.anio, embedding_modelo,
                    self.config.embedding_dimension, now,
                ))
                for chunk, embedding in zip(chunks, embeddings):
                    cur.execute("SELECT 1 FROM rag_fragmentos WHERE id=%s", (chunk.id,))
                    existed = cur.fetchone() is not None
                    cur.execute("""
                        INSERT INTO rag_fragmentos (
                            id, documento_hash, nombre_documento, texto, embedding,
                            institution_emisora, tipo_documento, tematica, anio,
                            pagina_desde, pagina_hasta, metadatos, procesado_ts
                        ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                        ON CONFLICT (id) DO UPDATE SET
                            texto=EXCLUDED.texto,
                            embedding=EXCLUDED.embedding,
                            institution_emisora=EXCLUDED.institution_emisora,
                            tipo_documento=EXCLUDED.tipo_documento,
                            tematica=EXCLUDED.tematica,
                            anio=EXCLUDED.anio,
                            pagina_desde=EXCLUDED.pagina_desde,
                            pagina_hasta=EXCLUDED.pagina_hasta,
                            metadatos=EXCLUDED.metadatos,
                            procesado_ts=EXCLUDED.procesado_ts
                    """, (
                        chunk.id, documento.documento_hash, documento.nombre,
                        chunk.texto, embedding, chunk.institution_emisora,
                        chunk.tipo_documento, chunk.tematica, chunk.anio,
                        chunk.pagina_desde, chunk.pagina_hasta, Jsonb({}),
                        now,
                    ))
                    if existed:
                        reused += 1
                    else:
                        insertados += 1
            conn.commit()
        return insertados, reused

    def documento_ya_procesado(self, documento_hash: str, embedding_modelo: str) -> bool:
        with self.conexion() as conn:
            with conn.cursor() as cur:
                cur.execute("""
                    SELECT 1
                    FROM rag_documentos
                    WHERE documento_hash = %s
                      AND embedding_modelo = %s
                      AND embedding_dimension = %s
                """, (
                    documento_hash,
                    embedding_modelo,
                    self.config.embedding_dimension,
                ))
                return cur.fetchone() is not None

    def actualizar_metadatos_documento(self, documento) -> None:
        with self.conexion() as conn:
            with conn.cursor() as cur:
                cur.execute("""
                    UPDATE rag_documentos
                    SET nombre=%s,
                        procedencia=%s,
                        institution_emisora=%s,
                        tipo_documento=%s,
                        tematica=%s,
                        anio=%s
                    WHERE documento_hash=%s
                """, (
                    documento.nombre,
                    documento.procedencia,
                    documento.institution_emisora,
                    documento.tipo_documento,
                    documento.tematica,
                    documento.anio,
                    documento.documento_hash,
                ))
                cur.execute("""
                    UPDATE rag_fragmentos
                    SET nombre_documento=%s,
                        institution_emisora=%s,
                        tipo_documento=%s,
                        tematica=%s,
                        anio=%s
                    WHERE documento_hash=%s
                """, (
                    documento.nombre,
                    documento.institution_emisora,
                    documento.tipo_documento,
                    documento.tematica,
                    documento.anio,
                    documento.documento_hash,
                ))
            conn.commit()

    def buscar(
        self,
        embedding: list[float],
        limite: int,
        tematica: str | None = None,
        tipo_documento: str | None = None,
        threshold: float | None = None,
    ) -> list[dict]:
        filtros = []
        params_filtro: list[object] = []
        if tematica:
            filtros.append("tematica = %s")
            params_filtro.append(tematica)
        if tipo_documento:
            filtros.append("tipo_documento = %s")
            params_filtro.append(tipo_documento)
        where = (" WHERE " + " AND ".join(filtros)) if filtros else ""
        query = f"""
            SELECT id, nombre_documento, texto, institution_emisora,
                   tipo_documento, tematica, anio, pagina_desde, pagina_hasta,
                   metadatos, procesado_ts,
                   embedding <=> %s::vector AS distancia
            FROM rag_fragmentos
            {where}
            ORDER BY embedding <=> %s::vector
            LIMIT %s
        """
        params = [embedding] + params_filtro + [embedding, limite]
        with self.conexion() as conn:
            with conn.cursor() as cur:
                cur.execute(query, tuple(params))
                rows = cur.fetchall()
        resultados = []
        for row in rows:
            distancia = float(row[11])
            if threshold is not None and distancia > threshold:
                continue
            resultados.append({
                "id": row[0],
                "documento": row[1],
                "texto": row[2],
                "institution_emisora": row[3],
                "tipo_documento": row[4],
                "tematica": row[5],
                "anio": row[6],
                "pagina_desde": row[7],
                "pagina_hasta": row[8],
                "metadatos": row[9],
                "procesado_ts": row[10].isoformat() if row[10] else None,
                "distancia": distancia,
                "relevancia": max(0.0, 1.0 - distancia),
            })
        return resultados
