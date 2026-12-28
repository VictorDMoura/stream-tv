function getDefaultServerUrl() as String
    return ""
end function

function normalizeServerUrl(rawUrl as String) as String
    url = rawUrl.Trim()
    if url = "" then return ""
    if Instr(1, url, " ") > 0 or Instr(1, url, Chr(9)) > 0 or Instr(1, url, Chr(10)) > 0 or Instr(1, url, Chr(13)) > 0
        return ""
    end if

    lower = LCase(url)
    if Instr(1, url, "://") > 0 and Left(lower, 7) <> "http://" and Left(lower, 8) <> "https://"
        return ""
    end if
    if Left(lower, 7) <> "http://" and Left(lower, 8) <> "https://"
        url = "http://" + url
        lower = LCase(url)
    end if

    schemeLen = 7
    if Left(lower, 8) = "https://" then schemeLen = 8
    rest = Mid(url, schemeLen + 1)
    if rest = "" then return ""

    while Right(url, 1) = "/"
        url = Left(url, Len(url) - 1)
    end while

    if Len(url) <= schemeLen then return ""
    return url
end function

function loadSavedServerUrl() as String
    section = CreateObject("roRegistrySection", "StreamTVConfig")
    if section <> invalid
        saved = section.Read("serverUrl")
        if saved <> invalid
            normalized = normalizeServerUrl(saved)
            if normalized <> "" then return normalized
        end if
    end if

    return normalizeServerUrl(getDefaultServerUrl())
end function

function saveServerUrl(url as String) as Boolean
    normalized = normalizeServerUrl(url)
    if normalized = "" then return false

    section = CreateObject("roRegistrySection", "StreamTVConfig")
    if section = invalid then return false

    section.Write("serverUrl", normalized)
    return section.Flush()
end function
