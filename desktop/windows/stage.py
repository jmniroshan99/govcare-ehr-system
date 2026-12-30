"""Stage a clean local server from redistributable runtimes and reviewed application files."""
from pathlib import Path
from importlib import metadata
import base64
import hashlib
import os
import shutil
import sys
import zipfile

root = Path(__file__).resolve().parents[2]
cache = root / "build/installer"
stage = cache / "payload"
if stage.exists():
    if stage.is_symlink() or stage.is_junction() or stage.resolve() != cache.resolve() / "payload":
        raise RuntimeError("Unexpected staging path")
    shutil.rmtree(stage)
stage.mkdir()


def copy(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


pg = Path(os.getenv("GOVCARE_PG_HOME", r"C:\Program Files\PostgreSQL\18"))
for folder in ("bin", "lib", "share"):
    shutil.copytree(pg / folder, stage / "postgres" / folder)
for file in ("server_license.txt", "commandlinetools_3rd_party_licenses.txt"):
    copy(pg / file, stage / "postgres" / file)
copy(root / "spring-api/target-windows/govcare-ehr-api-1.0.0.jar", stage / "server.jar")
copy(Path(__file__).with_name("V62__local_setup.sql"), stage / "setup/V62__local_setup.sql")
with zipfile.ZipFile(cache / "java.zip") as archive:
    archive.extractall(stage / "jre")
next((stage / "jre").glob("*/bin/java.exe")).parents[1].rename(stage / "java")

python = stage / "python"
packages = python / "packages"
with zipfile.ZipFile(cache / "python.zip") as archive:
    archive.extractall(python)
with zipfile.ZipFile(cache / "waitress.zip") as archive:
    archive.extractall(packages)
(python / "python312._pth").write_text("python312.zip\n.\npackages\n../ML_Server\nimport site\n")

# Only ship files listed in the installed wheels, never the venv or pip cache.
if sys.version_info[:2] != (3, 12):
    raise RuntimeError("Use the verified Python 3.12 ML build environment")
for line in (root / "ML_Server/requirements.txt").read_text().splitlines():
    if "==" in line:
        name, version = line.split("==")
        if metadata.version(name) != version:
            raise RuntimeError("ML version mismatch for " + name)
deps = """asgiref cloudpickle colorama contourpy cycler django fonttools joblib kiwisolver
llvmlite matplotlib numba numpy packaging pandas pillow pyjwt pyparsing python-dateutil
pytz scikit-learn scipy shap six slicer sqlparse threadpoolctl tqdm tzdata xgboost"""
for name in deps.split():
    package = metadata.distribution(name)
    for file in package.files:
        if file.is_absolute() or set(file.parts) & {"..", "__pycache__", "tests", "test"}:
            continue
        if file.name in {"direct_url.json", "RECORD"} or file.suffix == ".pyc":
            continue
        source = package.locate_file(file)
        if file.hash:
            with source.open("rb") as stream:
                digest = hashlib.file_digest(stream, file.hash.mode).digest()
            if base64.urlsafe_b64encode(digest).decode().rstrip("=") != file.hash.value:
                raise RuntimeError("Package file differs from wheel: " + str(file))
        copy(source, packages / file)

for glob in ("ML_Server/ml_server/*.py", "ML_Server/renal_service/**/*.py",
             "ml-training/serving_input_contract.json", "ml-training/data_contracts/current_five_year_readiness.json",
             "ml-training/artifacts/*/metadata.json", "ml-training/artifacts/*/model.joblib",
             "ml-training/preprocessing/__init__.py", "ml-training/preprocessing/normalize_units.py",
             "ml-training/preprocessing/longitudinal_features.py", "ml-training/explainability/*.py"):
    for source in root.glob(glob):
        if source.name != "tests.py":
            copy(source, stage / source.relative_to(root))
print("Staged local server", stage)
