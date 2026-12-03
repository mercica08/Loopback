# LoopBack: walk one donation through the whole Phase 3B workflow from PowerShell.
# Usage (app must be running):   .\docs\demo-flow.ps1
# It uses the demo accounts only and creates ONE new demo donation each time you run it.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080'

function Login($email) {
    $body = ConvertTo-Json -InputObject @{ email = $email; password = 'Demo@1234' }
    (Invoke-RestMethod -Method Post -Uri "$base/api/auth/login" -ContentType 'application/json' -Body $body).token
}

function Call($method, $path, $token, $body) {
    $headers = @{ Authorization = "Bearer $token" }
    if ($null -ne $body) {
        Invoke-RestMethod -Method $method -Uri "$base$path" -Headers $headers -ContentType 'application/json' `
            -Body (ConvertTo-Json -InputObject $body -Depth 6)
    } else {
        Invoke-RestMethod -Method $method -Uri "$base$path" -Headers $headers
    }
}

$donor = Login 'priya.donor@demo.loopback.test'
$ngo   = Login 'asha.ngo@demo.loopback.test'

$start = (Get-Date).AddDays(1).Date.AddHours(10)
$slot  = @{ start = $start.ToString('s'); end = $start.AddHours(2).ToString('s') }

Write-Host '1. Donor offers 12 notebooks'
$donation = Call Post '/api/donations' $donor @{
    categoryId = 1; itemName = 'Demo notebooks (script)'; description = 'Created by demo-flow.ps1'; condition = 'GOOD'
    totalQuantity = 12; allowSplit = $false; areaId = 1; pickupAddress = '12 Demo Street, Adyar'
    handlingInstructions = 'Keep dry'; slots = @($slot)
}
$id = $donation.id
Write-Host "   donation id = $id"

Write-Host '2. NGO (Asha) asks for all 12'
$req = Call Post "/api/donations/$id/requests" $ngo @{ quantity = 12 }

Write-Host '3. Donor looks at the donation and accepts the request'
$detail = Call Get "/api/donations/$id" $donor $null
$slotId = $detail.slots[0].id
$plan = Call Post "/api/donations/$id/accept" $donor @{ requestIds = @($req.id); slotId = $slotId; consolidate = $false }
$planId = $plan.planIds[0]
Write-Host "   plan id = $planId"

Write-Host '4. Donor reports handing over 12 items'
$rec = Call Post "/api/plans/$planId/handover" $donor @{ quantity = 12 }

Write-Host '5. NGO confirms it received 12'
$done = Call Post "/api/deliveries/$($rec.recordId)/confirm" $ngo @{ quantity = 12 }
Write-Host "   delivery status: $($done.status)"

Write-Host '6. Final donation status and audit trail'
$final = Call Get "/api/donations/$id" $donor $null
Write-Host "   donation status: $($final.donation.status)"
(Call Get "/api/donations/$id/timeline" $donor $null) | Select-Object occurredAt, type, actorName, fromStatus, toStatus, quantity | Format-Table -AutoSize
