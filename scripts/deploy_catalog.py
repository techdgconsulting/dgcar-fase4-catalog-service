#!/usr/bin/env python3
"""Aplica o Deployment do Catalog com imagem imutável em destino explícito."""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

IMAGEM = re.compile(r"^[a-z0-9][a-z0-9._:/-]*@sha256:[a-f0-9]{64}$")
NOME = re.compile(r"^[a-z0-9]([-a-z0-9]*[a-z0-9])?$")


def executar(comando, *, entrada=None, capturar=False):
    return subprocess.run(comando, input=entrada, text=True, check=True,
                          stdout=subprocess.PIPE if capturar else None).stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kubeconfig", required=True)
    parser.add_argument("--context", required=True)
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--image", required=True)
    parser.add_argument("--manifest", default="k8s/deployment.yaml")
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--dry-run", action="store_true", help="valida no servidor sem aplicar")
    args = parser.parse_args()
    if not IMAGEM.fullmatch(args.image):
        parser.error("a imagem deve ser informada como repositório@sha256:<64 hexadecimais>")
    if not NOME.fullmatch(args.namespace) or len(args.namespace) > 63:
        parser.error("namespace inválido")
    if not args.context.strip() or args.timeout < 1 or args.timeout > 900:
        parser.error("contexto ou timeout inválido")
    if not Path(args.kubeconfig).is_file() or not Path(args.manifest).is_file():
        parser.error("kubeconfig ou manifesto não encontrado")

    base = ["kubectl", "--kubeconfig", args.kubeconfig, "--context", args.context, "--namespace", args.namespace]
    contextos = executar(["kubectl", "--kubeconfig", args.kubeconfig, "config", "get-contexts", "-o", "name"], capturar=True)
    if args.context not in contextos.splitlines():
        parser.error("contexto ausente no kubeconfig informado")
    manifesto = executar(base + ["set", "image", "--local", "-f", args.manifest,
                                 "catalog=" + args.image, "-o", "json"], capturar=True)
    objeto = json.loads(manifesto)
    if objeto.get("kind") != "Deployment" or objeto.get("metadata", {}).get("name") != "catalog":
        parser.error("o manifesto deve conter o Deployment catalog")
    namespace_manifesto = objeto["metadata"].get("namespace")
    if namespace_manifesto and namespace_manifesto != args.namespace:
        parser.error("namespace do manifesto diverge do destino")
    containers = objeto.get("spec", {}).get("template", {}).get("spec", {}).get("containers", [])
    if sum(c.get("name") == "catalog" and c.get("image") == args.image for c in containers) != 1:
        parser.error("não foi possível definir a imagem do container catalog")
    executar(base + ["apply", "--dry-run=server", "-f", "-"], entrada=manifesto)
    if args.dry_run:
        print("Validação no servidor concluída; nenhum recurso foi aplicado.")
        return
    executar(base + ["apply", "-f", "-"], entrada=manifesto)
    executar(base + ["rollout", "status", "deployment/catalog", "--timeout=" + str(args.timeout) + "s"])
    atual = executar(base + ["get", "deployment/catalog", "-o", "json"], capturar=True)
    imagem_atual = next((c.get("image") for c in json.loads(atual)["spec"]["template"]["spec"]["containers"]
                         if c.get("name") == "catalog"), None)
    if imagem_atual != args.image:
        raise RuntimeError("imagem do Deployment mudou durante a verificação")
    print("Rollout concluído com a imagem informada.")


if __name__ == "__main__":
    try:
        main()
    except (subprocess.CalledProcessError, OSError, RuntimeError, ValueError) as exc:
        print("Falha no deploy:", exc, file=sys.stderr)
        sys.exit(1)
