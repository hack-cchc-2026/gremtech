import os
from dataclasses import dataclass

try:
    from dotenv import load_dotenv
except ImportError:
    load_dotenv = None

if load_dotenv is not None:
    from pathlib import Path
    load_dotenv(Path(__file__).resolve().parents[3] / ".env")


@dataclass(frozen=True)
class RagConfig:
    corpus_dir: str | None
    embedding_provider: str
    embedding_model: str
    embedding_dimension: int
    chunk_size: int
    chunk_overlap: int
    search_limit: int
    distance_threshold: float
    db_host: str
    db_port: int
    db_name: str
    db_user: str
    db_password: str

    @classmethod
    def from_env(cls) -> "RagConfig":
        return cls(
            corpus_dir=os.getenv("RAG_CORPUS_DIR"),
            embedding_provider=os.getenv("RAG_EMBEDDING_PROVIDER", "sentence_transformers"),
            embedding_model=os.getenv(
                "RAG_EMBEDDING_MODEL",
                "sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2",
            ),
            embedding_dimension=int(os.getenv("RAG_EMBEDDING_DIMENSION", "384")),
            chunk_size=int(os.getenv("RAG_CHUNK_SIZE", "1200")),
            chunk_overlap=int(os.getenv("RAG_CHUNK_OVERLAP", "180")),
            search_limit=int(os.getenv("RAG_SEARCH_LIMIT", "5")),
            distance_threshold=float(os.getenv("RAG_DISTANCE_THRESHOLD", "0.45")),
            db_host=os.getenv("RAG_DB_HOST", os.getenv("POSTGRES_HOST", "localhost")),
            db_port=int(os.getenv("RAG_DB_PORT", os.getenv("POSTGRES_PORT", "5432"))),
            db_name=os.getenv("RAG_DB_NAME", os.getenv("POSTGRES_DB", "gremtech")),
            db_user=os.getenv("RAG_DB_USER", os.getenv("POSTGRES_USER", "gremtech")),
            db_password=os.getenv("RAG_DB_PASSWORD", os.getenv("POSTGRES_PASSWORD", "cambiar-en-local")),
        )
