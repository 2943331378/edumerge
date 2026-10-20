"""部署脚本加固回归检查（静态校验，无需基础设施）。

运行：python -m unittest scripts/tests/test_deploy_hardening.py
"""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
DEPLOY_SCRIPT = ROOT / "scripts" / "deploy_prod.sh"
WORKFLOW = ROOT / ".github" / "workflows" / "deploy.yml"


class DeployHardeningTest(unittest.TestCase):
    def test_deploy_script_sets_umask_077_right_after_strict_mode(self):
        lines = [l.strip() for l in DEPLOY_SCRIPT.read_text(encoding="utf-8").splitlines()]
        strict_idx = lines.index("set -Eeuo pipefail")
        umask_idx = next(
            (i for i, l in enumerate(lines) if re.fullmatch(r"umask\s+077", l)), None
        )
        self.assertIsNotNone(umask_idx, "deploy_prod.sh 必须包含 umask 077")
        self.assertGreater(umask_idx, strict_idx)
        # 必须在任何文件创建（如 mkdir/备份）之前，且距严格模式不远
        self.assertLess(umask_idx - strict_idx, 5)
        before = lines[strict_idx + 1:umask_idx]
        self.assertFalse(any(l.startswith(("mkdir", "mktemp", "gzip", "mysqldump")) for l in before))

    def test_workflow_has_no_script_stop_option(self):
        # appleboy/ssh-action 不支持 script_stop，出现会导致 CI 参数报错
        text = WORKFLOW.read_text(encoding="utf-8")
        self.assertNotRegex(text, r"(?m)^\s*script_stop\s*:")


if __name__ == "__main__":
    unittest.main()
