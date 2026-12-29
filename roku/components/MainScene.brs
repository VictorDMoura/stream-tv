sub init()
    m.items = []
    m.task = invalid
    m.detailsTask = invalid
    m.pendingItem = invalid
    m.pendingAudioTracks = []
    m.activeDialogMode = ""
    m.baseUrl = loadSavedServerUrl()

    m.serverLabel = m.top.findNode("serverLabel")
    m.statusLabel = m.top.findNode("statusLabel")
    m.movieList = m.top.findNode("movieList")
    m.videoPlayer = m.top.findNode("videoPlayer")

    m.movieList.observeField("itemSelected", "onMovieSelected")
    m.videoPlayer.observeField("state", "onVideoStateChanged")

    updateServerLabel()

    if m.baseUrl = ""
        m.statusLabel.text = "Configure o endereco do servidor StreamTV para comecar."
        openServerConfigDialog(true)
    else
        loadCatalog()
    end if
end sub

function isStringVal(v as Dynamic) as Boolean
    if v = invalid then return false
    t = type(v)
    return (t = "String" or t = "roString")
end function

function isBoolVal(v as Dynamic) as Boolean
    if v = invalid then return false
    t = type(v)
    return (t = "Boolean" or t = "roBoolean")
end function

function isNumVal(v as Dynamic) as Boolean
    if v = invalid then return false
    t = type(v)
    return (t = "Integer" or t = "roInt" or t = "roInteger" or t = "Float" or t = "roFloat" or t = "Double" or t = "roDouble")
end function

function joinStrings(items as Object, sep as String) as String
    if type(items) <> "roArray" or items.count() = 0 then return ""
    result = items[0]
    for i = 1 to items.count() - 1
        result = result + sep + items[i]
    end for
    return result
end function

sub updateServerLabel()
    if m.baseUrl = ""
        m.serverLabel.text = "Servidor: nao configurado"
    else
        m.serverLabel.text = "Servidor: " + m.baseUrl
    end if
end sub

sub stopCatalogTask()
    if m.task <> invalid
        m.task.unobserveField("items")
        m.task.unobserveField("errorMessage")
        m.task.control = "STOP"
        m.task = invalid
    end if
end sub

sub stopDetailsTask()
    if m.detailsTask <> invalid
        m.detailsTask.unobserveField("details")
        m.detailsTask.unobserveField("errorMessage")
        m.detailsTask.control = "STOP"
        m.detailsTask = invalid
    end if
end sub

sub loadCatalog()
    if m.baseUrl = ""
        openServerConfigDialog(true)
        return
    end if

    stopCatalogTask()
    updateServerLabel()
    m.statusLabel.text = "Carregando catalogo de " + m.baseUrl + "..."
    m.task = CreateObject("roSGNode", "CatalogTask")
    m.task.baseUrl = m.baseUrl
    m.task.observeField("items", "onCatalogLoaded")
    m.task.observeField("errorMessage", "onCatalogError")
    m.task.control = "run"
end sub

sub onCatalogLoaded()
    if m.task = invalid then return
    m.items = m.task.items
    root = CreateObject("roSGNode", "ContentNode")
    for each item in m.items
        node = root.createChild("ContentNode")
        node.title = item.title
    end for
    m.movieList.content = root
    m.movieList.setFocus(true)
    if m.items.count() = 0
        m.statusLabel.text = "0 titulo(s) encontrados. Verifique STREAMTV_MEDIA_DIRS no backend."
    else
        m.statusLabel.text = m.items.count().toStr() + " titulo(s) encontrados."
    end if
end sub

sub onCatalogError()
    if m.task = invalid then return
    m.statusLabel.text = m.task.errorMessage
    m.movieList.setFocus(true)
end sub

sub onMovieSelected()
    idx = m.movieList.itemSelected
    if idx < 0 or idx >= m.items.count() then return

    stopDetailsTask()
    item = m.items[idx]
    m.pendingItem = item
    m.pendingAudioTracks = []
    m.statusLabel.text = "Consultando faixas de audio de " + item.title + "..."

    m.detailsTask = CreateObject("roSGNode", "MediaDetailsTask")
    m.detailsTask.baseUrl = m.baseUrl
    m.detailsTask.mediaId = item.id
    m.detailsTask.observeField("details", "onMediaDetailsLoaded")
    m.detailsTask.observeField("errorMessage", "onMediaDetailsError")
    m.detailsTask.control = "run"
end sub

sub onMediaDetailsLoaded()
    if m.pendingItem = invalid or m.detailsTask = invalid then return
    details = m.detailsTask.details
    tracks = []

    if type(details) = "roAssociativeArray" and details.DoesExist("audioTracks") and type(details.audioTracks) = "roArray"
        tracks = details.audioTracks
    end if

    if tracks.count() = 0
        startPlayback(m.pendingItem, 0)
    else if tracks.count() = 1
        startPlayback(m.pendingItem, resolveAudioIndex(tracks[0], 0))
    else
        m.pendingAudioTracks = tracks
        openAudioTrackDialog(m.pendingItem, tracks)
    end if
end sub

sub onMediaDetailsError()
    if m.pendingItem = invalid or m.detailsTask = invalid then return
    m.statusLabel.text = "Aviso: usando audio padrao (" + m.detailsTask.errorMessage + ")"
    startPlayback(m.pendingItem, 0)
end sub

function resolveAudioIndex(track as Object, fallback as Integer) as Integer
    if type(track) = "roAssociativeArray" and track.DoesExist("audioIndex") and isNumVal(track.audioIndex)
        return Int(track.audioIndex)
    end if
    return fallback
end function

function formatAudioTrackLabel(track as Object, idx as Integer) as String
    label = "Faixa " + (idx + 1).toStr()
    if type(track) = "roAssociativeArray"
        parts = []
        if track.DoesExist("language") and isStringVal(track.language) and track.language.Trim() <> ""
            parts.push(UCase(track.language.Trim()))
        end if
        if track.DoesExist("title") and isStringVal(track.title) and track.title.Trim() <> ""
            parts.push(track.title.Trim())
        end if
        if track.DoesExist("codec") and isStringVal(track.codec) and track.codec.Trim() <> ""
            parts.push(UCase(track.codec.Trim()))
        end if
        if track.DoesExist("channels") and isNumVal(track.channels)
            parts.push(Int(track.channels).toStr() + "ch")
        end if
        if parts.count() > 0
            label = joinStrings(parts, " - ")
        end if
        if track.DoesExist("defaultTrack") and isBoolVal(track.defaultTrack) and track.defaultTrack
            label = label + " [Padrao]"
        end if
    end if
    return label
end function

sub openAudioTrackDialog(item as Object, tracks as Object)
    buttons = []
    for i = 0 to tracks.count() - 1
        buttons.push(formatAudioTrackLabel(tracks[i], i))
    end for
    buttons.push("Cancelar")

    dialog = CreateObject("roSGNode", "Dialog")
    dialog.title = "Escolha o audio"
    dialog.message = item.title
    dialog.buttons = buttons
    dialog.observeField("buttonSelected", "onAudioDialogButtonSelected")
    dialog.observeField("wasClosed", "onDialogClosed")

    m.activeDialogMode = "audio"
    m.top.dialog = dialog
end sub

sub onAudioDialogButtonSelected()
    if m.top.dialog = invalid then return
    idx = m.top.dialog.buttonSelected
    item = m.pendingItem
    tracks = m.pendingAudioTracks
    dismissDialog()

    if item <> invalid and idx >= 0 and idx < tracks.count()
        startPlayback(item, resolveAudioIndex(tracks[idx], idx))
    else
        m.pendingItem = invalid
        m.pendingAudioTracks = []
        m.statusLabel.text = m.items.count().toStr() + " titulo(s) encontrados."
        m.movieList.setFocus(true)
    end if
end sub

sub openOptionsDialog()
    dialog = CreateObject("roSGNode", "Dialog")
    dialog.title = "Opcoes do StreamTV"
    if m.baseUrl = ""
        dialog.message = "Servidor atual: nao configurado"
    else
        dialog.message = "Servidor atual: " + m.baseUrl
    end if
    dialog.buttons = ["Atualizar catalogo", "Configurar servidor", "Cancelar"]
    dialog.observeField("buttonSelected", "onOptionsDialogButtonSelected")
    dialog.observeField("wasClosed", "onDialogClosed")

    m.activeDialogMode = "options"
    m.top.dialog = dialog
end sub

sub onOptionsDialogButtonSelected()
    if m.top.dialog = invalid then return
    idx = m.top.dialog.buttonSelected
    dismissDialog()

    if idx = 0
        loadCatalog()
    else if idx = 1
        openServerConfigDialog(false)
    else
        m.movieList.setFocus(true)
    end if
end sub

sub openServerConfigDialog(isInitial as Boolean)
    dialog = CreateObject("roSGNode", "KeyboardDialog")
    dialog.title = "Configurar servidor StreamTV"
    dialog.message = "Informe a URL do backend na rede local (ex.: http://192.168.1.100:8080)"
    if m.baseUrl <> ""
        dialog.text = m.baseUrl
    else
        dialog.text = "http://"
    end if

    if isInitial
        dialog.buttons = ["Salvar e conectar"]
    else
        dialog.buttons = ["Salvar e conectar", "Cancelar"]
    end if

    dialog.observeField("buttonSelected", "onServerConfigButtonSelected")
    dialog.observeField("wasClosed", "onDialogClosed")

    m.activeDialogMode = "server"
    m.top.dialog = dialog
end sub

sub onServerConfigButtonSelected()
    if m.top.dialog = invalid then return
    idx = m.top.dialog.buttonSelected
    rawUrl = m.top.dialog.text
    dismissDialog()

    if idx = 0
        normalized = normalizeServerUrl(rawUrl)
        if normalized = ""
            m.statusLabel.text = "URL invalida. Use o formato http://IP:8080"
            m.movieList.setFocus(true)
            return
        end if

        if not saveServerUrl(normalized)
            m.statusLabel.text = "Aviso: nao foi possivel salvar a URL na memoria da TV."
        end if

        m.baseUrl = normalized
        updateServerLabel()
        loadCatalog()
    else
        m.movieList.setFocus(true)
    end if
end sub

sub dismissDialog()
    m.activeDialogMode = ""
    if m.top.dialog <> invalid
        m.top.dialog.unobserveField("buttonSelected")
        m.top.dialog.unobserveField("wasClosed")
        m.top.dialog.close = true
        m.top.dialog = invalid
    end if
end sub

sub onDialogClosed()
    if m.activeDialogMode = "" then return
    m.activeDialogMode = ""
    m.pendingItem = invalid
    m.pendingAudioTracks = []
    if m.items.count() > 0
        m.statusLabel.text = m.items.count().toStr() + " titulo(s) encontrados."
    end if
    m.movieList.setFocus(true)
end sub

sub startPlayback(item as Object, audioIndex as Integer)
    m.pendingItem = invalid
    m.pendingAudioTracks = []

    content = CreateObject("roSGNode", "ContentNode")
    content.title = item.title
    content.url = m.baseUrl + "/api/media/" + item.id + "/hls/" + audioIndex.toStr() + "/index.m3u8"
    content.streamformat = "hls"

    m.statusLabel.text = "Reproduzindo: " + item.title
    m.videoPlayer.content = content
    m.videoPlayer.visible = true
    m.videoPlayer.setFocus(true)
    m.videoPlayer.control = "play"
end sub

sub onVideoStateChanged()
    state = m.videoPlayer.state
    if state = "buffering"
        m.statusLabel.text = "Carregando stream HLS..."
    else if state = "playing"
        m.statusLabel.text = "Reproduzindo..."
    else if state = "finished"
        closePlayer()
    else if state = "error"
        err = m.videoPlayer.errorMsg
        closePlayer()
        m.statusLabel.text = "Erro ao reproduzir: " + err
    end if
end sub

sub closePlayer()
    m.videoPlayer.control = "stop"
    m.videoPlayer.visible = false
    if m.items.count() > 0
        m.statusLabel.text = m.items.count().toStr() + " titulo(s) encontrados."
    end if
    m.movieList.setFocus(true)
end sub

function onKeyEvent(key as String, press as Boolean) as Boolean
    if not press then return false

    if key = "back" and m.videoPlayer.visible
        closePlayer()
        return true
    else if key = "options" and not m.videoPlayer.visible
        openOptionsDialog()
        return true
    else if key = "replay" and not m.videoPlayer.visible
        loadCatalog()
        return true
    end if

    return false
end function
