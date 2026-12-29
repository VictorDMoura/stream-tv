function getDefaultServerUrl() as String
    return ""
end function

function isValidPortString(portStr as String) as Boolean
    length = Len(portStr)
    if length < 1 or length > 5 then return false

    value = 0
    for i = 1 to length
        code = Asc(Mid(portStr, i, 1))
        if code < 48 or code > 57 then return false
        value = value * 10 + (code - 48)
    end for

    return value >= 1 and value <= 65535
end function

function isValidHostnameChars(hostStr as String) as Boolean
    length = Len(hostStr)
    if length = 0 or length > 253 then return false

    labelLength = 0
    previousWasHyphen = false
    for i = 1 to length
        code = Asc(Mid(hostStr, i, 1))
        isDigit = (code >= 48 and code <= 57)
        isUpper = (code >= 65 and code <= 90)
        isLower = (code >= 97 and code <= 122)
        isHyphen = (code = 45)
        if code = 46
            if labelLength = 0 or labelLength > 63 or previousWasHyphen then return false
            labelLength = 0
            previousWasHyphen = false
        else
            if not (isDigit or isUpper or isLower or isHyphen) then return false
            if labelLength = 0 and isHyphen then return false
            labelLength = labelLength + 1
            if labelLength > 63 then return false
            previousWasHyphen = isHyphen
        end if
    end for

    return labelLength > 0 and not previousWasHyphen
end function

function countIpv6Groups(part as String) as Integer
    if part = "" then return 0

    groupCount = 1
    groupLength = 0
    length = Len(part)
    for i = 1 to length
        code = Asc(Mid(part, i, 1))
        isDigit = (code >= 48 and code <= 57)
        isUpperHex = (code >= 65 and code <= 70)
        isLowerHex = (code >= 97 and code <= 102)
        if code = 58
            if groupLength = 0 then return -1
            groupCount = groupCount + 1
            groupLength = 0
        else
            if not (isDigit or isUpperHex or isLowerHex) then return -1
            groupLength = groupLength + 1
            if groupLength > 4 then return -1
        end if
    end for

    if groupLength = 0 then return -1
    return groupCount
end function

function isValidIpv6Address(ipv6Str as String) as Boolean
    if ipv6Str = "" or Instr(1, ipv6Str, ":::") > 0 then return false

    compressionIndex = Instr(1, ipv6Str, "::")
    if compressionIndex = 0
        return countIpv6Groups(ipv6Str) = 8
    end if

    leftPart = Left(ipv6Str, compressionIndex - 1)
    rightPart = Mid(ipv6Str, compressionIndex + 2)
    if Instr(1, rightPart, "::") > 0 then return false

    leftCount = countIpv6Groups(leftPart)
    rightCount = countIpv6Groups(rightPart)
    if leftCount < 0 or rightCount < 0 then return false
    return leftCount + rightCount < 8
end function

function normalizeServerUrl(rawUrl as String) as String
    url = rawUrl.Trim()
    if url = "" then return ""

    for i = 1 to Len(url)
        code = Asc(Mid(url, i, 1))
        if code <= 32 or code = 127 then return ""
    end for

    if Instr(1, url, Chr(34)) > 0 or Instr(1, url, Chr(39)) > 0 or Instr(1, url, "\") > 0
        return ""
    end if
    if Instr(1, url, "@") > 0 or Instr(1, url, "?") > 0 or Instr(1, url, "#") > 0
        return ""
    end if

    lower = LCase(url)
    scheme = "http://"
    authority = url

    schemeSep = Instr(1, url, "://")
    if schemeSep > 0
        if Left(lower, 7) = "http://"
            scheme = "http://"
            authority = Mid(url, 8)
        else if Left(lower, 8) = "https://"
            scheme = "https://"
            authority = Mid(url, 9)
        else
            return ""
        end if
    end if

    if Right(authority, 1) = "/"
        authority = Left(authority, Len(authority) - 1)
    end if

    if authority = "" or Instr(1, authority, "/") > 0 or Right(authority, 1) = ":"
        return ""
    end if

    hostPart = ""
    portPart = ""

    if Left(authority, 1) = "["
        closeIdx = Instr(1, authority, "]")
        if closeIdx <= 2 then return ""

        ipv6 = Mid(authority, 2, closeIdx - 2)
        if not isValidIpv6Address(ipv6) then return ""

        hostPart = Left(authority, closeIdx)
        rest = Mid(authority, closeIdx + 1)
        if rest <> ""
            if Left(rest, 1) <> ":" then return ""
            portPart = Mid(rest, 2)
            if not isValidPortString(portPart) then return ""
        end if
    else
        colonIdx = Instr(1, authority, ":")
        if colonIdx > 0
            if Instr(colonIdx + 1, authority, ":") > 0 then return ""
            hostPart = Left(authority, colonIdx - 1)
            portPart = Mid(authority, colonIdx + 1)
            if not isValidPortString(portPart) then return ""
        else
            hostPart = authority
        end if

        if not isValidHostnameChars(hostPart) then return ""
    end if

    if portPart <> ""
        return scheme + hostPart + ":" + portPart
    end if

    return scheme + hostPart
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
