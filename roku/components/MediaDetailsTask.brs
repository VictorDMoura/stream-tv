sub init()
    m.top.functionName = "fetchDetails"
end sub

sub fetchDetails()
    url = m.top.baseUrl + "/api/media/" + m.top.mediaId
    http = CreateObject("roUrlTransfer")
    port = CreateObject("roMessagePort")
    http.setMessagePort(port)
    http.SetCertificatesFile("common:/certs/ca-bundle.crt")
    http.InitClientCertificates()
    http.setUrl(url)

    if not http.AsyncGetToString()
        m.top.errorMessage = "Falha ao consultar detalhes em " + url
        return
    end if

    msg = wait(10000, port)
    if type(msg) = "roUrlEvent"
        code = msg.GetResponseCode()
        if code = 200
            parsed = ParseJson(msg.GetString())
            if type(parsed) = "roAssociativeArray"
                m.top.details = parsed
            else
                m.top.errorMessage = "Resposta JSON invalida ao consultar faixas."
            end if
        else
            m.top.errorMessage = "Erro HTTP " + code.toStr() + " ao consultar detalhes da midia."
        end if
    else
        m.top.errorMessage = "Tempo esgotado ao consultar faixas de audio."
    end if
end sub
