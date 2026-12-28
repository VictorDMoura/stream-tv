sub init()
    m.top.functionName = "fetchCatalog"
end sub

sub fetchCatalog()
    url = m.top.baseUrl + "/api/media"
    http = CreateObject("roUrlTransfer")
    port = CreateObject("roMessagePort")
    http.setMessagePort(port)
    http.SetCertificatesFile("common:/certs/ca-bundle.crt")
    http.InitClientCertificates()
    http.setUrl(url)

    if not http.AsyncGetToString()
        m.top.errorMessage = "Falha ao iniciar requisicao para " + url + " (aperte * para configurar o servidor)"
        return
    end if

    msg = wait(10000, port)
    if type(msg) = "roUrlEvent"
        code = msg.GetResponseCode()
        if code = 200
            parsed = ParseJson(msg.GetString())
            if type(parsed) = "roArray"
                m.top.items = parsed
            else
                m.top.errorMessage = "Resposta JSON invalida do servidor em " + url
            end if
        else
            m.top.errorMessage = "Erro HTTP " + code.toStr() + " em " + url + " (aperte * para ajustar o servidor)"
        end if
    else
        m.top.errorMessage = "Tempo esgotado conectando em " + url + " (verifique IP/Firewall ou aperte *)"
    end if
end sub
