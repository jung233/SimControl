"""Run the host-side policy tests with a JDK. Usage: python venus/test.py --jdk PATH_TO_BIN"""
import argparse
import subprocess
import tempfile
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--jdk', type=Path, required=True)
    jdk = parser.parse_args().jdk
    root = Path(__file__).resolve().parents[1]
    src = root / 'src/io/github/wificalling/simcontrol'
    classes = ('CountryPolicy CallRepairPolicy CountrySnapshot SmsModel Policy IpAddress '
               'RecoveryState IconPolicy CellStatus StatusComparison SmsActivation '
               'ImsServiceStatus ReportedProcess WifiReconnectPolicy NetworkSwitchState '
               'PhoneCallScope ImsMethods VenusActivation').split()
    tests = sorted((root / 'tests').glob('*Test.java')) + sorted((root / 'venus/tests').glob('*Test.java'))
    with tempfile.TemporaryDirectory() as out:
        subprocess.run([jdk / 'javac', '--release', '8', '-encoding', 'UTF-8', '-d', out,
                        *(src / (name + '.java') for name in classes), *tests], check=True)
        for test in tests:
            subprocess.run([jdk / 'java', '-ea', '-cp', out,
                            'io.github.wificalling.simcontrol.' + test.stem], check=True)
    print(f'{len(tests)} tests passed')


if __name__ == '__main__':
    main()
