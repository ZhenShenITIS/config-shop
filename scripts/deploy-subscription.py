"""Build on the Actions runner and stream the image to the subscription node."""
import os
import shlex
import subprocess
import tempfile
from pathlib import Path


def required(name):
    value = os.environ.get(name)
    if not value:
        raise SystemExit(f"Set {name} in GitHub Actions")
    return value


def deploy(temp):
    host = required("SUBPAGE_HOST")
    user = required("SUBPAGE_USER")
    directory = required("SUBPAGE_DIR")
    revision = required("GITHUB_SHA")
    run_number = required("GITHUB_RUN_NUMBER")
    key = required("SUBPAGE_SSH_KEY")
    password = required("SUBPAGE_ROOT_PASSWORD")
    # Keep secrets out of child process environments, including Docker builds.
    del os.environ["SUBPAGE_SSH_KEY"], os.environ["SUBPAGE_ROOT_PASSWORD"]
    if not directory.startswith("/") or user.startswith("-") or "@" in user:
        raise SystemExit("Check SUBPAGE_USER and the absolute SUBPAGE_DIR")
    if "\n" in password or "\r" in password:
        raise SystemExit("SUBPAGE_ROOT_PASSWORD must be a single line")

    identity = temp / "identity"
    identity.touch(mode=0o600)
    identity.write_text(key.replace("\r", "").rstrip("\n") + "\n")
    known_hosts = temp / "known_hosts"
    pinned = os.environ.pop("SUBPAGE_KNOWN_HOSTS", "").strip()
    if pinned:
        known_hosts.write_text(pinned + "\n")
    else:
        print("::warning::SUBPAGE_KNOWN_HOSTS is unset. Trusting the first host key for this run.", flush=True)

    ssh = [
        "ssh", "-T", "-F", "/dev/null", "-i", str(identity),
        "-p", os.environ.get("SUBPAGE_PORT") or "22",
        "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes",
        "-o", "ConnectTimeout=15", "-o", "ServerAliveInterval=30",
        "-o", "ServerAliveCountMax=5", "-o", f"UserKnownHostsFile={known_hosts}",
        "-o", "StrictHostKeyChecking=yes" if pinned else "StrictHostKeyChecking=accept-new",
        f"{user}@{host}",
    ]
    machine = subprocess.check_output([*ssh, "uname -m"], text=True).strip()
    arch = {"x86_64": "amd64", "aarch64": "arm64"}.get(machine)
    if not arch:
        raise SystemExit(f"Unsupported subscription node architecture: {machine}")

    image = "crump-subpage:local"
    subprocess.run([
        "docker", "build", "--platform", f"linux/{arch}", "-t", image,
        "--label", f"org.opencontainers.image.revision={revision}",
        "-f", "frontend/subscription/Dockerfile", "frontend",
    ], check=True)

    script = Path("scripts/subscription-node.sh").read_text()
    override = Path("frontend/subscription/docker-compose.override.yml").read_text()
    command = shlex.join(["bash", "-c", script, "--", directory, revision, run_number, override])
    remote = shlex.join(["su", "-", "root", "-c", command])
    # Never send binary data until su has consumed the password and the root
    # script has checked Compose. No PTY: no echo or newline conversions.
    with subprocess.Popen([*ssh, remote], stdin=subprocess.PIPE, stdout=subprocess.PIPE) as session:
        session.stdin.write(password.encode() + b"\n")
        session.stdin.flush()
        result = session.stdout.readline()
        if result == b"READY\n":
            subprocess.run(["docker", "image", "save", image], stdout=session.stdin, check=True)
        session.stdin.close()
        if session.wait() or result not in (b"READY\n", b"SKIPPED\n"):
            raise SystemExit("Subscription deployment failed. Check SSH, su and Compose output.")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="subpage-") as directory:
        deploy(Path(directory))
