"""Validate the service's EnvironmentFile values without logging secrets or using the network."""

import argparse
import os
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--require-legacy-payment', action='store_true')
    parser.add_argument('--require-oss', action='store_true')
    parser.add_argument('--require-delivery', action='store_true')
    args = parser.parse_args()
    env = os.environ
    errors = []

    def require(*names):
        for name in names:
            if not env.get(name, '').strip():
                errors.append(f'{name} is required')

    def readable_file(name):
        value = env.get(name, '')
        if value:
            path = Path(value)
            if not (path.is_absolute() and path.is_file() and os.access(path, os.R_OK)):
                errors.append(f'{name} must reference a readable file by absolute path')

    require('DB_HOST', 'DB_NAME', 'DB_USERNAME', 'DB_PASSWORD', 'REDIS_PASSWORD',
            'JWT_ADMIN_SECRET', 'JWT_USER_SECRET', 'WECHAT_APPID', 'WECHAT_SECRET')
    for name in ('JWT_ADMIN_SECRET', 'JWT_USER_SECRET'):
        if env.get(name) and len(env[name].encode('utf-8')) < 32:
            errors.append(f'{name} needs at least 32 bytes for HS256')
    if env.get('JWT_ADMIN_SECRET') and env['JWT_ADMIN_SECRET'] == env.get('JWT_USER_SECRET'):
        errors.append('JWT_ADMIN_SECRET and JWT_USER_SECRET must be independent')

    payment_identity = ('WECHAT_MCHID', 'WECHAT_MCH_SERIAL_NO', 'WECHAT_PRIVATE_KEY_FILE_PATH',
                        'WECHAT_API_V3_KEY', 'WECHAT_PLATFORM_PUBLIC_KEY_ID',
                        'WECHAT_PLATFORM_PUBLIC_KEY_FILE_PATH', 'WECHAT_PAY_CERT_FILE_PATH')
    if args.require_legacy_payment or any(env.get(name) for name in payment_identity):
        require(*payment_identity[:4], 'WECHAT_NOTIFY_URL', 'WECHAT_REFUND_NOTIFY_URL')
        if env.get('WECHAT_API_V3_KEY') and len(env['WECHAT_API_V3_KEY'].encode('utf-8')) != 32:
            errors.append('WECHAT_API_V3_KEY must be 32 bytes')
        if env.get('WECHAT_PLATFORM_PUBLIC_KEY_ID') or env.get('WECHAT_PLATFORM_PUBLIC_KEY_FILE_PATH'):
            require('WECHAT_PLATFORM_PUBLIC_KEY_ID', 'WECHAT_PLATFORM_PUBLIC_KEY_FILE_PATH')
            if not env.get('WECHAT_PLATFORM_PUBLIC_KEY_ID', '').startswith('PUB_KEY_ID_'):
                errors.append('WECHAT_PLATFORM_PUBLIC_KEY_ID must start with PUB_KEY_ID_')
        else:
            require('WECHAT_PAY_CERT_FILE_PATH')

        for name in ('WECHAT_PRIVATE_KEY_FILE_PATH', 'WECHAT_PLATFORM_PUBLIC_KEY_FILE_PATH',
                     'WECHAT_PAY_CERT_FILE_PATH'):
            readable_file(name)

    for name, route in [('WECHAT_NOTIFY_URL', '/notify/paySuccess'),
                        ('WECHAT_REFUND_NOTIFY_URL', '/notify/refundSuccess')]:
        if env.get(name):
            try:
                url = urlsplit(env[name])
                valid = (url.scheme == 'https' and url.hostname and not url.username and
                         not url.password and not url.query and not url.fragment and url.path == route)
            except ValueError:
                valid = False
            if not valid:
                errors.append(f'{name} must be a public HTTPS URL with path {route}')

    oss = ('ALI_OSS_ENDPOINT', 'ALI_OSS_REGION', 'ALI_OSS_BUCKET_NAME',
           'ALI_OSS_ACCESS_KEY_ID', 'ALI_OSS_ACCESS_KEY_SECRET')
    if args.require_oss or any(env.get(name) for name in oss):
        require(*oss)
        if env.get('ALI_OSS_ENDPOINT') and not re.fullmatch(r'[A-Za-z0-9.-]+', env['ALI_OSS_ENDPOINT']):
            errors.append('ALI_OSS_ENDPOINT must contain only the hostname')
    if args.require_delivery:
        require('BAIDU_MAP_AK')

    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1
    print('Production environment static checks passed')
    return 0


if __name__ == '__main__':
    sys.exit(main())
