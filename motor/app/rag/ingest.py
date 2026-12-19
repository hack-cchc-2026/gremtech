import json

from .config import RagConfig
from .service import RagService


def main() -> None:
    config = RagConfig.from_env()
    rag = RagService(config)
    resultado = rag.ingestar()
    print(json.dumps(resultado, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
