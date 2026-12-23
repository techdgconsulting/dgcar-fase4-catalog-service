import importlib.util
import json
import subprocess
import sys
import unittest
from unittest.mock import patch
from pathlib import Path

spec = importlib.util.spec_from_file_location("deploy_catalog", Path(__file__).resolve().parents[1] / "scripts" / "deploy_catalog.py")
deploy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(deploy)
IMAGE = "ghcr.io/equipe/catalog@sha256:" + "a" * 64


class DeployCatalogTest(unittest.TestCase):
    def args(self, *extra):
        return ["deploy_catalog.py", "--kubeconfig", "config", "--context", "local", "--namespace", "teste", "--image", IMAGE, *extra]

    def objeto(self, imagem=IMAGE):
        return json.dumps({"kind": "Deployment", "metadata": {"name": "catalog"}, "spec": {"template": {"spec": {"containers": [{"name": "catalog", "image": imagem}]}}}})

    def test_dry_run_valida_no_servidor_sem_aplicar(self):
        with patch.object(sys, "argv", self.args("--dry-run")), patch.object(deploy.Path, "is_file", return_value=True), \
             patch.object(deploy, "executar", side_effect=["local\n", self.objeto(), None]) as executar:
            deploy.main()
        self.assertEqual(3, executar.call_count)
        self.assertIn("--dry-run=server", executar.call_args_list[-1].args[0])

    def test_deploy_exige_validacao_aplicacao_rollout_e_imagem(self):
        with patch.object(sys, "argv", self.args()), patch.object(deploy.Path, "is_file", return_value=True), \
             patch.object(deploy, "executar", side_effect=["local\n", self.objeto(), None, None, None, self.objeto()]) as executar:
            deploy.main()
        comandos = [chamada.args[0] for chamada in executar.call_args_list]
        self.assertIn("--dry-run=server", comandos[2])
        self.assertIn("apply", comandos[3])
        self.assertIn("rollout", comandos[4])

    def test_rejeita_tag_mutavel_antes_de_acessar_cluster(self):
        args = self.args()
        args[args.index("--image") + 1] = "ghcr.io/equipe/catalog:latest"
        with patch.object(sys, "argv", args), patch.object(deploy, "executar") as executar:
            with self.assertRaises(SystemExit):
                deploy.main()
        executar.assert_not_called()

    def test_nao_aplica_quando_contexto_nao_existe(self):
        with patch.object(sys, "argv", self.args()), patch.object(deploy.Path, "is_file", return_value=True), \
             patch.object(deploy, "executar", return_value="outro\n") as executar:
            with self.assertRaises(SystemExit):
                deploy.main()
        self.assertEqual(1, executar.call_count)

    def test_detecta_imagem_alterada_apos_rollout(self):
        with patch.object(sys, "argv", self.args()), patch.object(deploy.Path, "is_file", return_value=True), \
             patch.object(deploy, "executar", side_effect=["local\n", self.objeto(), None, None, None, self.objeto("outra")]):
            with self.assertRaises(RuntimeError):
                deploy.main()

    def test_falha_na_validacao_no_servidor_impede_aplicacao(self):
        falha = subprocess.CalledProcessError(1, ["kubectl", "apply", "--dry-run=server"])
        with patch.object(sys, "argv", self.args()), patch.object(deploy.Path, "is_file", return_value=True), \
             patch.object(deploy, "executar", side_effect=["local\n", self.objeto(), falha]) as executar:
            with self.assertRaises(subprocess.CalledProcessError):
                deploy.main()
        self.assertEqual(3, executar.call_count)


if __name__ == "__main__":
    unittest.main()
