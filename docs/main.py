import os
import re
import subprocess


def define_env(env):

    arch4s_version_string = ''
    """
    Start by attempting to read git describe --tags
    """
    if not arch4s_version_string:
        try:
            arch4s_version_string = subprocess.run(
                ['git', 'describe', '--tags'], capture_output=True, text=True, check=True
            ).stdout.strip()
        except Exception:
            arch4s_version_string = ''
    """
    If that fails then fall back on the CI_LATEST_TAG env var passed manually to the build environment
    """
    if not arch4s_version_string:
        try:
            arch4s_version_string = env.conf['extra']['local']['tag']
        except (KeyError, TypeError):
            arch4s_version_string = ''
    if not arch4s_version_string:
        arch4s_version_string = os.environ.get('CI_LATEST_TAG', '')
    """
    Finally fall back on something :/
    """
    if not arch4s_version_string:
        arch4s_version_string = 'latest'
    """
    If git describe tells us that this is NOT a git tag but git tag + some offset, we need to add -SNAPSHOT to match sbt
    """
    if re.compile('.+-[0-9]+-g[0-9a-z]{8}').match(arch4s_version_string):
        arch4s_version_string = arch4s_version_string[0:-1] + '-SNAPSHOT'
    elif re.compile('.+-[0-9]+-[0-9a-z]{8}').match(arch4s_version_string):
        arch4s_version_string = arch4s_version_string + '-SNAPSHOT'

    @env.macro
    def arch4s_version():
        return arch4s_version_string
