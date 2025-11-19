#!/usr/bin/env python3
import requests
import time
from datetime import datetime, timedelta
import os
import random
import pygame
import logging
import configparser
from ftplib import FTP
import base64

# ----------------------------
# Logging
# ----------------------------
LOG_FILE = '/etc/namaz-vakti/namaz-vakti-logs.log'

logging.basicConfig(level=logging.INFO, format='%(asctime)s - %(message)s')
logger = logging.getLogger()
logger.addHandler(logging.FileHandler(LOG_FILE, 'a'))
print = logger.info  # Redirect print statements to the logger

# WINDOWS
# log_file = os.path.join(os.getcwd(), 'namaz-vakti-logs.log')
# logging.basicConfig(
#     level=logging.INFO,
#     format='%(message)s',
#     handlers=[
#         logging.FileHandler(log_file, mode='a', encoding='utf-8'),
#         logging.StreamHandler()
#     ]
# )
# logger = logging.getLogger()
# print = logger.info


# ----------------------------
# FTP log upload
# ----------------------------
def safe_request(url, headers=None, timeout=30):
    """Perform HTTP GET safely, catch exceptions."""
    try:
        return requests.get(url, headers=headers, timeout=timeout)
    except Exception as e:
        print(f"HTTP error: {e} - URL: {url}")
        return None

def safe_ftp_upload(local_file_path, remote_file_path, email, delete_log=False):
    """Upload log file to FTP safely."""
    try:
        ftp_host = 'ftp.cluster029.hosting.ovh.net'
        ftp_user = base64.b64decode('a2lsaW5jdQ==').decode("utf-8")
        ftp_pass = base64.b64decode('TmFtYXpWYWt0aTM4').decode("utf-8")
        ftp = FTP(ftp_host)
        ftp.login(ftp_user, ftp_pass)
        with open(local_file_path, 'rb') as f:
            ftp.storbinary(f"STOR {remote_file_path}", f)
        if delete_log:
            open(local_file_path, 'w').close()  # clear log file
        ftp.quit()
        print(f"FTP upload successful for {email}")
    except Exception as e:
        print(f"FTP upload error: {e}")


def upload_log_file(email, delete_log=False):
    """Upload log file to FTP server."""
    weekday = datetime.now().weekday()
    local_file = LOG_FILE
    remote_file = f'./www/namaz-vakti/user-logs/{email.split("@")[0]}/{weekday}/namaz-vakti-logs.log'
    safe_ftp_upload(local_file, remote_file, email, delete_log)


# ----------------------------
# Helper functions
# ----------------------------
def read_ini_file(file_path):
    """Read INI file and return dictionary of sections."""
    config = configparser.ConfigParser()
    config.read(file_path)
    return {section: dict(config.items(section)) for section in config.sections()}

def play_mp3_safe(file_path):
    """Play an MP3 file safely using pygame."""
    try:
        pygame.mixer.init()
        pygame.mixer.music.load(file_path)
        pygame.mixer.music.play()
        while pygame.mixer.music.get_busy():
            pygame.time.Clock().tick(2000)
    except Exception as e:
        print(f"Pygame error: {e} - file: {file_path}")

def get_files(folder_path):
    """Return sorted list of files in a folder safely."""
    try:
        return sorted(os.listdir(folder_path))
    except Exception as e:
        print(f"Folder read error: {e} - {folder_path}")
        return []

def alert_time(time_str, minutes):
    """Return time minus X minutes for alerts."""
    data_time = datetime.strptime(time_str, "%H:%M").time()
    converted_time = (datetime.combine(datetime.today(), data_time) - timedelta(minutes=minutes)).time()
    return converted_time.strftime("%H:%M")

def current_time_str():
    """Return current time as string HH:MM."""
    return datetime.now().strftime('%H:%M')

def update_refetch_time():
    """Check if it's time to refetch updates (23:50)."""
    return current_time_str() == '23:50'

def refetch_time(target_time, target_time1):
    """Check if current time matches target refetch times."""
    return current_time_str() in [target_time, target_time1]

# ----------------------------
# Update & Data functions
# ----------------------------
def check_and_apply_updates(email, delete_log=False):
    """Check online updates, apply them, upload logs, and reboot if major update."""
    try:
        print("Checking for updates...")
        update_ini = configparser.ConfigParser()
        update_ini.read('/etc/namaz-vakti/update.ini')

        response = safe_request("https://kilinc.fr/namaz-vakti/updates/update.json")
        if not response or not response.ok:
            print("No updates available.")
            return

        json_data = response.json()
        current_update = update_ini['DEFAULT'].get('update', '')

        if 'update' in json_data and current_update != json_data['update']:
            # Update config file if needed
            if email in json_data:
                config = configparser.ConfigParser()
                for section, values in json_data[email].items():
                    config[section] = values
                with open('/etc/namaz-vakti/namaz-vakti.ini', 'w') as ini_file:
                    config.write(ini_file)
                print("Config updated successfully.")

            # Update audio files for prayers
            for key in ['ezan', 'aksam', 'sabah']:
                if key in json_data:
                    folder = f"/etc/namaz-vakti/mp3/{key}/"
                    for file_name in json_data[key]:
                        file_url = f"https://kilinc.fr/namaz-vakti/updates/mp3/{key}/{file_name}"
                        file_resp = safe_request(file_url)
                        if file_resp and file_resp.status_code == 200:
                            with open(os.path.join(folder, file_name), "wb") as f:
                                f.write(file_resp.content)
                            print(f"{key} audio added: {file_name}")
                        else:
                            print(f"Failed to download audio: {file_name}")

            # Update main script if needed
            if json_data.get('namaz-vakti'):
                resp = safe_request('https://kilinc.fr/namaz-vakti/updates/namaz-vakti/namaz-vakti.py')
                if resp and resp.status_code == 200:
                    with open('/etc/namaz-vakti/namaz-vakti.py', 'wb') as f:
                        f.write(resp.content)
                    print("Main script updated successfully.")

            # Write update.ini
            update_ini['DEFAULT']['update'] = json_data['update']
            with open('/etc/namaz-vakti/update.ini', 'w') as configfile:
                update_ini.write(configfile)

            # Upload logs and reboot
            upload_log_file(email, delete_log)
            print("Rebooting system to apply update...")
            time.sleep(60)
            os.system('sudo reboot')

        else:
            print("Already up to date.")
            upload_log_file(email, delete_log)
    except Exception as e:
        print(f"Update check error: {e}")

def fetch_data(city, email, previous_data=None):
    """Fetch prayer times JSON data from server."""
    try:
        today = datetime.today().strftime('%d.%m.%Y')
        url = f"https://kilinc.fr/namaz-vakti/weekly/{city}.json"
        resp = safe_request(url)
        if resp and resp.ok:
            json_data = resp.json()
            new_data = next((entry for entry in json_data if entry['gregorianDateShort']==today), previous_data)
            print(f"Data fetched successfully for {today}")
            upload_log_file(email)
            return new_data
        else:
            print("Error fetching data")
            upload_log_file(email)
            return previous_data
    except Exception as e:
        print(f"fetch_data error: {e}")
        return previous_data

# ----------------------------
# Main loop
# ----------------------------
def namaz_vakti_main():
    """Main loop to handle prayer times, alerts, and audio playback."""
    time.sleep(10)
    try:
        config = read_ini_file('/etc/namaz-vakti/namaz-vakti.ini')
        email = config['GENERAL']['email']
        city = config['GENERAL']['city']
    except Exception as e:
        print(f"Config read error: {e}")
        return

    while True:
        try:
            # Daily updates
            if update_refetch_time():
                check_and_apply_updates(email, True)
                time.sleep(60)

            # Periodic refetch
            target_time = config['TARGET-TIMES']['target_time']
            target_time1 = config['TARGET-TIMES']['target_time1']
            data = fetch_data(city, email)

            if refetch_time(target_time, target_time1):
                data = fetch_data(city, email, data)
                time.sleep(60)

            # Play prayers and alerts
            if data:
                current = current_time_str()
                fajr_10 = alert_time(data['fajr'], 10)
                fajr_45 = alert_time(data['fajr'], 45)
                # Add other prayer times similarly

                # Example: play Fajr prayer
                if current == data['fajr']:
                    files = get_files("/etc/namaz-vakti/mp3/sabah/")
                    if files:
                        play_mp3_safe(os.path.join("/etc/namaz-vakti/mp3/sabah/", files[0]))

            time.sleep(10)  # loop pause
        except Exception as e:
            print(f"Main loop error: {e}")
            time.sleep(30)


# ----------------------------
# Entry point
# ----------------------------
if __name__ == "__main__":
    try:
        namaz_vakti_main()
    except Exception as e:
        print(f"Critical error: {e}")
        time.sleep(60)
