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



# LINUX
logging.basicConfig(level=logging.INFO, format='%(message)s')
logger = logging.getLogger()
logger.addHandler(logging.FileHandler('/etc/namaz-vakti/namaz-vakti-logs.log', 'a'))
print = logger.info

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


def read_ini_file(file_path):
    config = configparser.ConfigParser()
    config.read(file_path)
    config_dict = {section: dict(config.items(section)) for section in config.sections()}
    return config_dict


def upload_log_file(email, delete_log = False):
    email = email.split('@')[0]
    weekday = datetime.now().weekday()

    ftp_host = 'ftp.cluster029.hosting.ovh.net'
    ftp_user = 'a2lsaW5jdQ=='
    ftp_pass = 'TmFtYXpWYWt0aTM4'

    local_file_path = '/etc/namaz-vakti/namaz-vakti-logs.log'
    remote_file_path = f'./www/namaz-vakti/user-logs/{email}/{weekday}/namaz-vakti-logs.log'

    ftp = FTP(ftp_host)

    print(f"{datetime.now()} - Uploading Log File in FTP ...")

    try:
        ftp.login(base64.b64decode(ftp_user).decode("utf-8"), base64.b64decode(ftp_pass).decode("utf-8"))

    except Exception as e:
        print(f"{datetime.now()} - Failed to upload Log in: {e}")
        exit()

    # Try uploading the file
    try:
        with open(local_file_path, 'rb') as file:
            print(f"{datetime.now()} - Log File uploaded successfully in FTP !")
            ftp.storbinary(f"STOR {remote_file_path}", file)

        # Empty log file
        if delete_log:
            with open(local_file_path, "w") as file:
                pass

    except Exception as e:
        print(f"{datetime.now()} - Failed to upload Log File in FTP: {e}")
    finally:
        ftp.quit()


def check_and_apply_updates(email, delete_log = False):
    print(f"{datetime.now()} - Checking for updates ... ")
    update_INI = configparser.ConfigParser()
    update_INI.read('/etc/namaz-vakti/update.ini')

    url = f"https://kilinc.fr/namaz-vakti/updates/update.json"
    headers = {
        'accept': 'application/json',
    }
    response = requests.get(url, headers=headers)

    if response.ok:
        json_response = response.json()
        if json_response and 'update' in json_response and update_INI['DEFAULT']['update'] != json_response['update']:
            try:
                if email in json_response:
                    print(f"{datetime.now()} - Config file update ...")
                    config = configparser.ConfigParser()

                    for section, values in json_response[email].items():
                        config[section] = values

                    with open('/etc/namaz-vakti/namaz-vakti.ini', 'w') as ini_file:
                        config.write(ini_file)

                    print(f"{datetime.now()} - Config file updated successfully !")

                if 'ezan' in json_response:
                    print(f"{datetime.now()} - New Ezan will be added ...")

                    file_list = json_response.get("ezan", [])

                    for file_name in file_list:
                        file_url = f"https://kilinc.fr/namaz-vakti/updates/mp3/ezan/{file_name}"
                        file_response = requests.get(file_url)
                        if file_response.status_code == 200:
                            with open(os.path.join("/etc/namaz-vakti/mp3/ezan/", file_name), "wb") as f:
                                f.write(file_response.content)
                            print(f"{datetime.now()} - New Ezan {file_name} added ...")
                        else:
                            print(f"{datetime.now()} - Failed to download {file_name}: HTTP {file_response.status_code}")

                if 'aksam' in json_response:
                    print(f"{datetime.now()} - New Aksam Ezan will be added ...")

                    file_list = json_response.get("aksam", [])

                    for file_name in file_list:
                        file_url = f"https://kilinc.fr/namaz-vakti/updates/mp3/aksam/{file_name}"
                        file_response = requests.get(file_url)
                        if file_response.status_code == 200:
                            with open(os.path.join("/etc/namaz-vakti/mp3/aksam/", file_name), "wb") as f:
                                f.write(file_response.content)
                            print(f"{datetime.now()} - New Aksam Ezan {file_name} added ...")
                        else:
                            print(f"{datetime.now()} - Failed to download {file_name}: HTTP {file_response.status_code}")

                if 'sabah' in json_response:
                    print(f"{datetime.now()} - New Sabah Ezan will be added ...")

                    file_list = json_response.get("sabah", [])

                    for file_name in file_list:
                        file_url = f"https://kilinc.fr/namaz-vakti/updates/mp3/sabah/{file_name}"
                        file_response = requests.get(file_url)
                        if file_response.status_code == 200:
                            with open(os.path.join("/etc/namaz-vakti/mp3/sabah/", file_name), "wb") as f:
                                f.write(file_response.content)
                            print(f"{datetime.now()} - New Sabah Ezan {file_name} added ...")
                        else:
                            print(f"{datetime.now()} - Failed to download {file_name}: HTTP {file_response.status_code}")

                if 'namaz-vakti' in json_response and json_response['namaz-vakti']:
                    print(f"{datetime.now()} - Oh! Oh! MAJOR UPDATE ...")

                    namaz_vakti_response = requests.get('https://kilinc.fr/namaz-vakti/updates/namaz-vakti/namaz-vakti.py')

                    if namaz_vakti_response.status_code == 200:
                        with open('/etc/namaz-vakti/namaz-vakti.py', 'wb') as file:
                            file.write(namaz_vakti_response.content)
                        print(f"{datetime.now()} - YES ! namaz-vakti.py UPDATED SUCCESSFULLY !")
                    else:
                        print(f"{datetime.now()} - NO ! namaz-vakti.py NOT FOUND !")

                print(f"{datetime.now()} - End of updates")

                update_INI['DEFAULT']['update'] = json_response['update']
                with open('/etc/namaz-vakti/update.ini', 'w') as configfile:
                    update_INI.write(configfile)

                print(f"{datetime.now()} - -------> REBOOT <-------")
                upload_log_file(email)
                # REBOOT
                time.sleep(60)
                os.system('sudo reboot')
                time.sleep(15)

            except Exception as e:
                print(f"{datetime.now()} - Error while applying the update : {e}")
        else:
            print(f"{datetime.now()} - Already Up To Date")
    else:
        print(f"{datetime.now()} - Nothing to update")

    upload_log_file(email, delete_log)

    return True


def fetch_data(city, email, data = None):
    today_date = datetime.today().strftime('%d.%m.%Y')

    url = f"https://kilinc.fr/namaz-vakti/weekly/{city}.json"
    headers = {
        'accept': 'application/json',
    }
    response = requests.get(url, headers=headers)
    print(f"{datetime.now()} - Fetch data - Status code: {response.status_code}")

    if response.ok:
        json_response = response.json()
        new_data = next((entry for entry in json_response if entry['gregorianDateShort'] == today_date), None)

        if new_data:
            print(f"{datetime.now()} - Fetched Data - Imsak: {new_data['fajr']} - Gunes: {new_data['sunrise']} - Ogle: {new_data['dhuhr']} - Ikindi: {new_data['asr']} - Aksam: {new_data['maghrib']} - Yatsi: {new_data['isha']}")
        else:
            new_data = data
            print(f"{datetime.now()} - No data found for today's date")

        upload_log_file(email)
        return new_data
    else:
        print(f"{datetime.now()} - ERROR fetching data")

    upload_log_file(email)
    return False


def refetch_time(target_time, target_time1):
    now = datetime.now()

    t1 = datetime.strptime(target_time, "%H:%M:%S").time()
    t2 = datetime.strptime(target_time1, "%H:%M:%S").time()

    # Convert both to today's datetime
    dt1 = now.replace(hour=t1.hour, minute=t1.minute, second=t1.second, microsecond=0)
    dt2 = now.replace(hour=t2.hour, minute=t2.minute, second=t2.second, microsecond=0)

    # 30-second window
    return (
        abs((now - dt1).total_seconds()) <= 30
        or abs((now - dt2).total_seconds()) <= 30
    )

def update_refetch_time():
    now = datetime.now()
    target = now.replace(hour=23, minute=50, second=0, microsecond=0)
    return abs((now - target).total_seconds()) <= 30


def get_files_from_folder(folder_path):
    try:
        # Get the list of files in the specified folder
        files = os.listdir(folder_path)
        return files
    except OSError as e:
        print(f"{datetime.now()} - Error reading folder: {e}")
        return []


def play_mp3(file_path):
    try:
        pygame.mixer.init()
        pygame.mixer.music.load(file_path)
        pygame.mixer.music.play()

        # Wait until the ezan has finished playing
        while pygame.mixer.music.get_busy():
            pygame.time.Clock().tick(20000)
    except Exception as e:
        print(f"{datetime.now()} - Error Pygame: {e}")


def choose_play_ezan_file(folder_path, index, vakit, email):
    files_in_folder = get_files_from_folder(folder_path)

    # Ignore a specific filename
    files_in_folder = [f for f in files_in_folder if f != "test.py"]

    # Sort files alphabetically
    files_in_folder.sort()

    # Create full paths
    play_order = [os.path.join(folder_path, file_name) for file_name in files_in_folder]

    # Safety: avoid index error
    if not play_order:
        print("No valid ezan files found.")
        return 0

    # Select file
    file_path = play_order[index]

    print(f"{datetime.now()} - Playing {vakit} Ezan: {file_path} - index: {index}")
    play_mp3(file_path)
    upload_log_file(email)

    return len(play_order)


def alert_time(time, minutes):
    data_time = datetime.strptime(time, "%H:%M").time()
    # Subtract X minutes from the data time
    converted_data_time = (datetime.combine(datetime.today(), data_time) - timedelta(minutes=minutes)).time()
    formatted_time = converted_data_time.strftime("%H:%M")
    return formatted_time


def namaz_vakti():
    time.sleep(30)
    config = read_ini_file('/etc/namaz-vakti/namaz-vakti.ini')

    try:
        check_and_apply_updates(config['GENERAL']['email'])
    except Exception as e:
        print(f"{datetime.now()} - Update failed: {e}")

    data = fetch_data(config['GENERAL']['city'], config['GENERAL']['email'])

    imsak_index = 0
    aksam_index = 0
    ezan_index = 0

    last_update_day = None

    while True:
        try:
            # --- REFETCH AT 23:50 ONLY ONCE PER DAY ---
            if update_refetch_time():
                today = datetime.now().date()
                if last_update_day != today:
                    check_and_apply_updates(config['GENERAL']['email'], True)
                    last_update_day = today
                    print("Refetch done at 23:50")
                    time.sleep(60)

            if refetch_time(config['TARGET-TIMES']['target_time'], config['TARGET-TIMES']['target_time1']):
                data = fetch_data(config['GENERAL']['city'], config['GENERAL']['email'], data)
                time.sleep(60)

            if data:
                current_time = datetime.now().strftime('%H:%M')
                fajr_10 = alert_time(data['fajr'], 10)
                fajr_45 = alert_time(data['fajr'], 45)
                dhuhr_10 = alert_time(data['dhuhr'], 10)
                dhuhr_45 = alert_time(data['dhuhr'], 45)
                asr_10 = alert_time(data['asr'], 10)
                asr_45 = alert_time(data['asr'], 45)
                maghrib_10 = alert_time(data['maghrib'], 10)
                maghrib_45 = alert_time(data['maghrib'], 45)
                isha_10 = alert_time(data['isha'], 10)
                isha_45 = alert_time(data['isha'], 45)

                # Check if the current time is within the schedule for the current date
                if current_time == data['fajr']:
                    folder_path = '/etc/namaz-vakti/mp3/sabah/'
                    imsak_ezan = choose_play_ezan_file(folder_path, imsak_index, 'Imsak', config['GENERAL']['email'])
                    imsak_index = imsak_index + 1
                    if imsak_index >= imsak_ezan:
                        imsak_index = 0

                elif current_time == data['sunrise']:
                    folder_path = '/etc/namaz-vakti/mp3/bird/'
                    files_in_folder = get_files_from_folder(folder_path)
                    # Play a randomly selected audio file
                    random_file = random.choice(files_in_folder)
                    print(f"{datetime.now()} - Playing bird sound: {random_file}")
                    play_mp3(f"/etc/namaz-vakti/mp3/bird/{random_file}")
                    play_mp3(f"/etc/namaz-vakti/mp3/bird/{random_file}")
                    play_mp3(f"/etc/namaz-vakti/mp3/bird/{random_file}")
                    time.sleep(60)

                elif current_time == data['maghrib']:
                    folder_path = '/etc/namaz-vakti/mp3/aksam/'
                    aksam_ezan = choose_play_ezan_file(folder_path, aksam_index, 'Aksam', config['GENERAL']['email'])
                    aksam_index = aksam_index + 1
                    if aksam_index >= aksam_ezan:
                        aksam_index = 0

                elif current_time == data['dhuhr']:
                    folder_path = '/etc/namaz-vakti/mp3/ezan/'
                    ogle_ezan = choose_play_ezan_file(folder_path, ezan_index, 'Ogle', config['GENERAL']['email'])
                    ezan_index = ezan_index + 1
                    if ezan_index >= ogle_ezan:
                        ezan_index = 0

                elif current_time == data['asr']:
                    folder_path = '/etc/namaz-vakti/mp3/ezan/'
                    ikindi_ezan = choose_play_ezan_file(folder_path, ezan_index, 'Ikindi', config['GENERAL']['email'])
                    ezan_index = ezan_index + 1
                    if ezan_index >= ikindi_ezan:
                        ezan_index = 0

                elif current_time == data['isha']:
                    folder_path = '/etc/namaz-vakti/mp3/ezan/'
                    yatsi_ezan = choose_play_ezan_file(folder_path, ezan_index, 'Yatsi', config['GENERAL']['email'])
                    ezan_index = ezan_index + 1
                    if ezan_index >= yatsi_ezan:
                        ezan_index = 0

                elif (current_time == fajr_10 or current_time == dhuhr_10 or current_time == asr_10 or current_time == maghrib_10 or current_time == isha_10) and config['ALERTS']['alert10'] == 'True':
                    folder_path = '/etc/namaz-vakti/mp3/alert10/'
                    files_in_folder = get_files_from_folder(folder_path)
                    # Play a randomly selected audio file
                    random_file = random.choice(files_in_folder)
                    print(f"{datetime.now()} - Playing Alert 10min sound: {random_file}")
                    play_mp3(f"/etc/namaz-vakti/mp3/alert10/{random_file}")
                    time.sleep(60)

                elif (current_time == fajr_45 or current_time == dhuhr_45 or current_time == asr_45 or current_time == maghrib_45 or current_time == isha_45) and config['ALERTS']['alert45'] == 'True':
                    folder_path = '/etc/namaz-vakti/mp3/alert45/'
                    files_in_folder = get_files_from_folder(folder_path)
                    # Play a randomly selected audio file
                    random_file = random.choice(files_in_folder)
                    print(f"{datetime.now()} - Playing Alert 45min sound: {random_file}")
                    play_mp3(f"/etc/namaz-vakti/mp3/alert45/{random_file}")
                    time.sleep(60)
            
            time.sleep(10) # Pause to avoid 100% CPU
        
        except Exception as e:
            print(f"{datetime.now()} - Error in main function: {e}")
            time.sleep(30) 


namaz_vakti()
