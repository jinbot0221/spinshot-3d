"""정적 배포 구성 검사: Docker를 실행하지 않아도 기본적인 노출 실수를 차단합니다.

실제 Windows Docker / Cloudflare 외부 접속 기능을 실행·보장하는 검사는 아닙니다.
"""
from pathlib import Path
import yaml

ROOT = Path(__file__).resolve().parents[2]
SERVER = ROOT / 'server'


def test_private_api_port_remains_localhost_only():
    config = yaml.safe_load((SERVER / 'compose.yaml').read_text('utf-8'))
    ports = config['services']['api']['ports']
    assert ports == ['127.0.0.1:8006:8000']
    # A new container must not introduce another public host port.
    assert not config['services']['worker'].get('ports')


def test_cloudflared_is_internal_only_and_uses_docker_dns():
    quick = yaml.safe_load((SERVER / 'compose.quick-tunnel.yaml').read_text('utf-8'))
    assert set(quick['services']) == {'cloudflared'}
    tunnel = quick['services']['cloudflared']
    assert not tunnel.get('ports') and not tunnel.get('volumes')
    assert tunnel['command'][-1] == 'http://api:8000'
    assert tunnel['depends_on']['api']['condition'] == 'service_healthy'
    assert tunnel['restart'] == 'unless-stopped'


def test_one_click_scripts_and_url_extraction_exist():
    for name in ['START_ALL_QUICK.bat','SHOW_QUICK_URL.bat','CHECK_QUICK.bat',
                 'STOP_QUICK.bat','STOP_SERVER.bat']:
        assert (ROOT / name).is_file()
    script = (ROOT / 'scripts/Get-QuickTunnelUrl.ps1').read_text('utf-8')
    assert 'trycloudflare' in script
    assert '--no-log-prefix' in script
    assert 'SPINSHOT_API_TOKEN' not in script
    starter = (ROOT / 'START_ALL_QUICK.bat').read_text('ascii')
    assert 'START_EASY.bat' in starter
    assert 'choice /C YN' in starter  # explicit acknowledgement of public access


def test_android_accepts_dynamic_https_and_no_longer_requires_tailscale():
    base = ROOT / 'android/app/src/main/java/kr/lastore/spinshot'
    config = (base / 'ServerConfig.kt').read_text('utf-8')
    ui = (base / 'MainActivity.kt').read_text('utf-8')
    assert 'uri.scheme == "https"' in config
    assert 'AndroidKeyStore' in config
    assert 'trycloudflare.com' in ui
    assert 'Tailscale Serve HTTPS' not in ui


def test_no_shared_secret_or_prod_db_in_exported_tree():
    assert not (SERVER / '.env').exists()
    assert not (SERVER / 'runtime').exists()


def test_builtin_reconstruction_is_worker_only():
    services = yaml.safe_load((SERVER / 'compose.yaml').read_text('utf-8'))['services']
    assert services['api']['build']['target'] == 'api'
    assert services['worker']['build']['target'] == 'worker'
    assert services['worker']['environment']['SPINSHOT_RECON_COMMAND'].endswith('python /opt/spinshot/reconstruct.py}')
    assert services['api']['volumes'] == ['./runtime:/data']
    assert './runtime:/data' in services['worker']['volumes']
