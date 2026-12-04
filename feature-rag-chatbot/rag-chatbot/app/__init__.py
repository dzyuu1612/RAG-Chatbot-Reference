"""BlueAI RAG application package organized in strict MVC layers."""

import importlib
import importlib.abc
import importlib.machinery
import importlib.util
import sys
from types import CodeType, ModuleType

_LEGACY_PACKAGES = frozenset({
    "app.cli",
    "app.prompts",
    "app.repositories",
    "app.workers",
})

_LEGACY_MODULE_ALIASES = {
    "app.cli.chatbot": "app.controllers.cli_controller",
    "app.prompts.knowledge_base": "app.views.prompt_views",
    "app.repositories.faiss_repository": "app.models.faiss_model",
    "app.repositories.knowledge_base": "app.models.knowledge_base_model",
    "app.workers.ingestion": "app.controllers.ingestion_controller",
}


class _LegacyPackageLoader(importlib.abc.Loader):
    def create_module(
        self, spec: importlib.machinery.ModuleSpec
    ) -> ModuleType | None:
        return None

    def exec_module(self, module: ModuleType) -> None:
        module.__path__ = []


class _LegacyModuleAliasLoader(importlib.abc.InspectLoader):
    def __init__(self, target_name: str) -> None:
        self._target_name = target_name

    def create_module(
        self, spec: importlib.machinery.ModuleSpec
    ) -> ModuleType | None:
        return None

    def exec_module(self, module: ModuleType) -> None:
        target = importlib.import_module(self._target_name)
        sys.modules[module.__name__] = target
        parent_name, _, child_name = module.__name__.rpartition(".")
        parent = sys.modules.get(parent_name)
        if parent is not None:
            setattr(parent, child_name, target)

    def get_code(self, fullname: str) -> CodeType | None:
        target_spec = importlib.util.find_spec(self._target_name)
        if target_spec is None or target_spec.loader is None:
            return None
        get_code = getattr(target_spec.loader, "get_code", None)
        return get_code(self._target_name) if callable(get_code) else None

    def get_source(self, fullname: str) -> str | None:
        target_spec = importlib.util.find_spec(self._target_name)
        if target_spec is None or target_spec.loader is None:
            return None
        get_source = getattr(target_spec.loader, "get_source", None)
        return get_source(self._target_name) if callable(get_source) else None


class _LegacyMvcAliasFinder(importlib.abc.MetaPathFinder):
    def find_spec(
        self,
        fullname: str,
        path: object = None,
        target: ModuleType | None = None,
    ) -> importlib.machinery.ModuleSpec | None:
        if fullname in _LEGACY_PACKAGES:
            return importlib.machinery.ModuleSpec(
                fullname, _LegacyPackageLoader(), is_package=True
            )
        target_name = _LEGACY_MODULE_ALIASES.get(fullname)
        if target_name is not None:
            return importlib.machinery.ModuleSpec(
                fullname, _LegacyModuleAliasLoader(target_name)
            )
        return None


if not any(isinstance(finder, _LegacyMvcAliasFinder) for finder in sys.meta_path):
    sys.meta_path.append(_LegacyMvcAliasFinder())
