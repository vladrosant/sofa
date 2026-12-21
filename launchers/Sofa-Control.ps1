function Test-SofaHost($State) {
    try {
        if ($State.controlKey) {
            $reply = Invoke-RestMethod -Uri 'http://127.0.0.1:8765/api/status' -Headers @{Authorization="Sofa-Control $($State.controlKey)"} -TimeoutSec 2
            return [bool]$reply.running
        }
        $page = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8765/' -TimeoutSec 2
        return $page.Content -match '<title>Sofa'
    } catch { return $false }
}
