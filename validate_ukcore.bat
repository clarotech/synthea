@echo off
@rem ##########################################################################
@rem
@rem  Validate Synthea's UK Core FHIR output with the HL7 FHIR Validator
@rem
@rem  Usage:  validate_ukcore.bat [options] [folder]
@rem          validate_ukcore.bat --help
@rem
@rem  Exit codes: 0 = no errors, 1 = validation errors, 2 = setup problem
@rem
@rem ##########################################################################
setlocal EnableExtensions DisableDelayedExpansion

set "ROOT=%~dp0"
set "IG=fhir.r4.ukcore.stu2#2.0.1"
set "INPUT=%ROOT%output\fhir-ukc"
set "REPORT_DIR=%ROOT%output\validation"
set "TX="
set "SCT=uk"
set "UPDATE=0"
set "ADVISOR="
if exist "%ROOT%validate_ukcore_advisor.txt" set "ADVISOR=%ROOT%validate_ukcore_advisor.txt"
if not defined VALIDATOR_JAR set "VALIDATOR_JAR=%ROOT%lib\validator\validator_cli.jar"
if not defined VALIDATOR_JAVA_OPTS set "VALIDATOR_JAVA_OPTS=-Xmx4g"
set "VALIDATOR_URL=https://github.com/hapifhir/org.hl7.fhir.core/releases/latest/download/validator_cli.jar"

:parse
if "%~1"=="" goto :parsed
if /i "%~1"=="-h" goto :usage
if /i "%~1"=="--help" goto :usage
if /i "%~1"=="--no-tx" (
  set "TX=n/a"
  shift
  goto :parse
)
if /i "%~1"=="--update" (
  set "UPDATE=1"
  shift
  goto :parse
)
if /i "%~1"=="--ig" (
  if "%~2"=="" goto :missing_value
  set "IG=%~2"
  shift
  shift
  goto :parse
)
if /i "%~1"=="--tx" (
  if "%~2"=="" goto :missing_value
  set "TX=%~2"
  shift
  shift
  goto :parse
)
if /i "%~1"=="--sct" (
  if "%~2"=="" goto :missing_value
  set "SCT=%~2"
  shift
  shift
  goto :parse
)
if /i "%~1"=="--report-dir" (
  if "%~2"=="" goto :missing_value
  set "REPORT_DIR=%~f2"
  shift
  shift
  goto :parse
)
if /i "%~1"=="--advisor" (
  if "%~2"=="" goto :missing_value
  set "ADVISOR=%~f2"
  shift
  shift
  goto :parse
)
if /i "%~1"=="--no-advisor" (
  set "ADVISOR="
  shift
  goto :parse
)
set "ARG=%~1"
if "%ARG:~0,1%"=="-" (
  echo ERROR: unknown option %1. Run "%~nx0 --help" for usage.
  exit /b 2
)
set "INPUT=%~f1"
shift
goto :parse

:parsed
@rem ---- Checks --------------------------------------------------------------
where java >nul 2>&1
if errorlevel 1 (
  echo ERROR: java was not found on the PATH. Install Java 11 or newer.
  exit /b 2
)
if not exist "%INPUT%\" (
  echo ERROR: folder not found: %INPUT%
  echo Generate some patients first, e.g. run.bat -p 10
  exit /b 2
)
if defined ADVISOR if not exist "%ADVISOR%" (
  echo ERROR: advisor file not found: %ADVISOR%
  exit /b 2
)

@rem ---- Download the validator if needed -----------------------------------
if "%UPDATE%"=="1" if exist "%VALIDATOR_JAR%" del /q "%VALIDATOR_JAR%"
if not exist "%VALIDATOR_JAR%" (
  call :download
  if errorlevel 1 exit /b 2
)

@rem ---- Build the validator's argument file ---------------------------------
@rem The list of folders can be longer than cmd allows on one line, so the
@rem arguments go in a file that java reads with @file. Java treats "\" as an
@rem escape character in these files, so paths use "/" instead, and "#" starts
@rem a comment, so every value is quoted.
if not exist "%REPORT_DIR%\" mkdir "%REPORT_DIR%"
if errorlevel 1 (
  echo ERROR: could not create %REPORT_DIR%
  exit /b 2
)
set "ARGS=%REPORT_DIR%\validator-args.txt"
set "HTML=%REPORT_DIR%\ukcore-report.html"
set "JSON=%REPORT_DIR%\ukcore-results.json"
call :fwd "%VALIDATOR_JAR%" JAR_FWD
call :fwd "%HTML%" HTML_FWD
call :fwd "%JSON%" JSON_FWD

> "%ARGS%" (
  echo -jar
  echo "%JAR_FWD%"
  echo -version
  echo 4.0.1
  echo -ig
  echo "%IG%"
  echo -html-output
  echo "%HTML_FWD%"
  echo -output
  echo "%JSON_FWD%"
)
if /i "%TX%"=="n/a" (
  >> "%ARGS%" echo -tx
  >> "%ARGS%" echo "n/a"
) else (
  if defined TX (
    >> "%ARGS%" echo -tx
    >> "%ARGS%" echo "%TX%"
  )
  >> "%ARGS%" echo -sct
  >> "%ARGS%" echo "%SCT%"
)
if defined ADVISOR call :fwd "%ADVISOR%" ADVISOR_FWD
if defined ADVISOR (
  >> "%ARGS%" echo -advisor-file
  >> "%ARGS%" echo "%ADVISOR_FWD%"
)

@rem Pass the validator each folder that holds .json files, not each file. It
@rem reads all the files in a folder itself (but not its subfolders). Writing file
@rem names into the argument file would mangle accented patient names, because
@rem cmd writes the file in the OEM code page and Java reads it in the ANSI one.
set /a FILES=0
for /r "%INPUT%" %%F in (*.json) do set /a FILES+=1
if exist "%INPUT%\*.json" call :add_dir "%INPUT%"
for /d /r "%INPUT%" %%D in (*) do if exist "%%D\*.json" call :add_dir "%%D"
if %FILES%==0 (
  echo ERROR: no .json files found under %INPUT%
  exit /b 2
)

@rem ---- Validate ------------------------------------------------------------
echo Validating %FILES% file(s) under %INPUT%
echo   against %IG% (FHIR 4.0.1)
if /i "%TX%"=="n/a" (
  echo   terminology checks: off
) else (
  echo   terminology checks: on, SNOMED CT edition %SCT%
)
if defined ADVISOR (
  echo   hiding the messages listed in %ADVISOR%
) else (
  echo   showing all messages
)
echo.

if exist "%HTML%" del /q "%HTML%"
if exist "%JSON%" del /q "%JSON%"
java %VALIDATOR_JAVA_OPTS% "@%ARGS%"
set "RESULT=%ERRORLEVEL%"

echo.
if not exist "%JSON%" (
  echo ERROR: the validator stopped before validating anything ^(exit code %RESULT%^). See its messages above.
  echo It needs internet access to packages.fhir.org the first time it loads a package.
  exit /b 2
)
echo HTML report: %HTML%
echo JSON report: %JSON%
if "%RESULT%"=="0" (
  echo RESULT: no errors found.
  exit /b 0
)
echo RESULT: validation errors found ^(validator exit code %RESULT%^). See the reports above.
exit /b 1

@rem ---- Subroutines ---------------------------------------------------------
:add_dir
set "D=%~1"
set "D=%D:\=/%"
>> "%ARGS%" echo "%D%"
exit /b 0

:fwd
set "P=%~1"
set "%~2=%P:\=/%"
exit /b 0

:download
echo Downloading the HL7 FHIR Validator to %VALIDATOR_JAR%
for %%D in ("%VALIDATOR_JAR%") do if not exist "%%~dpD" mkdir "%%~dpD"
where curl >nul 2>&1
if not errorlevel 1 (
  curl -fL --retry 3 -o "%VALIDATOR_JAR%.part" "%VALIDATOR_URL%"
) else (
  powershell -NoProfile -Command "$ProgressPreference='SilentlyContinue'; Invoke-WebRequest -UseBasicParsing -Uri $env:VALIDATOR_URL -OutFile ($env:VALIDATOR_JAR + '.part')"
)
if errorlevel 1 goto :download_failed
if not exist "%VALIDATOR_JAR%.part" goto :download_failed
move /y "%VALIDATOR_JAR%.part" "%VALIDATOR_JAR%" >nul
exit /b 0

:download_failed
if exist "%VALIDATOR_JAR%.part" del /q "%VALIDATOR_JAR%.part"
echo ERROR: could not download %VALIDATOR_URL%
echo Download validator_cli.jar yourself and set VALIDATOR_JAR to its path.
exit /b 1

:missing_value
echo ERROR: %1 needs a value. Run "%~nx0 --help" for usage.
exit /b 2

:usage
echo Validate Synthea's UK Core FHIR output with the HL7 FHIR Validator.
echo.
echo Usage: %~nx0 [options] [folder]
echo.
echo   folder              Folder to validate, searched recursively for .json files.
echo                       Default: output\fhir-ukc
echo.
echo Options:
echo   --no-tx             Skip terminology checks (SNOMED CT, dm+d, value sets).
echo                       Much faster, and works offline once packages are cached.
echo   --ig PACKAGE        UK Core package to validate against.
echo                       Default: fhir.r4.ukcore.stu2#2.0.1
echo   --tx URL            Terminology server. Default: the validator's own (tx.fhir.org)
echo   --sct EDITION       SNOMED CT edition for terminology checks. Default: uk
echo   --report-dir DIR    Where to write the reports. Default: output\validation
echo   --advisor FILE      Validator advisor file listing messages to hide.
echo                       Default: validate_ukcore_advisor.txt, if present
echo   --no-advisor        Don't hide any messages
echo   --update            Download the latest validator again
echo   -h, --help          Show this help
echo.
echo Environment:
echo   VALIDATOR_JAR       Path to validator_cli.jar. Default: lib\validator\validator_cli.jar
echo                       It is downloaded from GitHub on first use.
echo   VALIDATOR_JAVA_OPTS Java options for the validator. Default: -Xmx4g
echo.
echo Exit codes: 0 = no errors, 1 = validation errors, 2 = setup problem
echo.
echo Examples:
echo   %~nx0
echo   %~nx0 --no-tx
echo   %~nx0 --ig fhir.r4.ukcore.stu3.currentbuild output\fhir-ukc
exit /b 0
