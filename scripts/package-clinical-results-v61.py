"""Package the complete source without installed dependencies, secrets or transient browser captures."""
from pathlib import Path
import hashlib
import json
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PREFIX = "GovCare_EHR_Clinical_Results_V61"


def include(path):
    relative = path.relative_to(ROOT)
    if any(part in {"node_modules", "target", ".git", "__pycache__"} or part.startswith(".venv") for part in relative.parts):
        return False
    if path.suffix in {".pyc", ".tsbuildinfo"} or path.name.endswith("-qa.html"):
        return False
    if path.name.startswith(".env") and path.name not in {".env.example", ".env.sample"}:
        return False
    if relative.as_posix().startswith(("verification/v60/browser/", "verification/v61/browser/")) and path.suffix in {".png", ".jpg", ".jpeg", ".webp"}:
        return False
    return path.is_file() and not path.is_symlink()


def main():
    output = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT.parent / f"{PREFIX}.zip"
    if output.is_relative_to(ROOT):
        raise ValueError("Write the archive outside the source tree")
    output.parent.mkdir(parents=True, exist_ok=True)
    files = sorted(p for p in ROOT.rglob("*") if include(p))
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for path in files:
            archive.write(path, f"{PREFIX}/{path.relative_to(ROOT).as_posix()}")
    with zipfile.ZipFile(output) as archive:
        if archive.testzip() is not None:
            raise RuntimeError("Archive CRC check failed")
        for required in ["README.md", "V61_POTASSIUM_PERCENTAGE_UPDATE.md", "package-lock.json", "spring-api/pom.xml",
                         "ML_Server/renal_service/inference.py", "ml-training/data/deidentified_monthly.csv",
                         "verification/v61/VERIFICATION.md", "verification/v61/clinical-results-synthetic.pdf"]:
            archive.getinfo(f"{PREFIX}/{required}")
        digest = hashlib.sha256(archive.read(f"{PREFIX}/ml-training/data/deidentified_monthly.csv")).hexdigest()
        if digest != "683e3ce49330922c91581e3f49896c611af0bc2da52abf1f9faea9567aff3da9":
            raise RuntimeError("Original dataset integrity check failed")
    result = {"path": str(output), "files": len(files), "bytes": output.stat().st_size,
              "sha256": hashlib.sha256(output.read_bytes()).hexdigest(), "crc_check": "passed"}
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
