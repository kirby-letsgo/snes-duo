; handshake.asm - source of the save-state regression cartridges built by rom_builder_handshake.c.
; Not assembled in CI: the bytes are checked in as C arrays. To regenerate (wla-dx 10.x):
;   wla-65816 -o hs_smp.o handshake.asm             && wlalink <link: hs_smp.o> hs_smp.sfc
;   wla-65816 -D PADTEST -o hs_pad.o handshake.asm  && wlalink <link: hs_pad.o> hs_pad.sfc
; then copy $00:8000-SpcCodeEnd into k_handshake_smp / k_handshake_pad and update the NMI
; addresses (wlalink -S prints the Nmi label).
;
; The S-CPU streams bytes to an SPC700 program over $2140/$2141 with a per-byte counter
; handshake (the pattern Square/others use for music upload); both sides spin on the ports.
; The SPC700 echoes the counter (ack) and publishes its running 8-bit sum on $F5; the CPU
; checks it after every ack. NMI counts frames and captures the auto-joypad result.
; WRAM results (direct page, bank $7E):
;   $10-$11 acks with matching sum  (progress; must keep increasing)
;   $12-$13 sum mismatches          (must stay 0)
;   $14-$15 NMI frame counter
;   $16-$17 last $4218 (stays 0 with PADTEST: auto-joypad is off)
;   $18-$19 sum of $4218 samples
;   $1A     $5A once the SPC program is running
;   $28-$29 16-bit sum of manually read ($4016) joypad words
.MEMORYMAP
  SLOTSIZE $8000
  DEFAULTSLOT 0
  SLOT 0 $8000
.ENDME
.ROMBANKSIZE $8000
.ROMBANKS 1

.SNESHEADER
  ID "SDHS"
  NAME "SD STATE HANDSHAKE   "
  SLOWROM
  LOROM
  CARTRIDGETYPE $00
  ROMSIZE $05
  SRAMSIZE $00
  COUNTRY $01
  LICENSEECODE $00
  VERSION $00
.ENDSNES

.SNESNATIVEVECTOR
  COP Empty
  BRK Empty
  ABORT Empty
  NMI Nmi
  UNUSED $0000
  IRQ Empty
.ENDNATIVEVECTOR

.SNESEMUVECTOR
  COP Empty
  UNUSED $0000
  ABORT Empty
  NMI Empty
  RESET Reset
  IRQBRK Empty
.ENDEMUVECTOR

.COMPUTESNESCHECKSUM

.BANK 0 SLOT 0
.ORG 0
.SECTION "Main" FORCE

Empty:
  rti

Reset:
  sei
  clc
  xce                 ; native mode
  rep #$38            ; 16-bit A/X/Y, binary mode
  .ACCU 16
  .INDEX 16
  ldx #$1FFF
  txs
  lda #$0000
  tcd                 ; direct page = $0000
  ldx #$0000
- stz $00,x           ; clear $0000-$00FF
  inx
  inx
  cpx #$0100
  bne -
  sep #$20
  .ACCU 8
  lda #$80
  sta $2100           ; forced blank
  stz $4200           ; no NMI / auto-joypad yet

; ---- upload the SPC700 program with the IPL protocol ----
  lda #$AA
- cmp $2140
  bne -
  lda #$BB
- cmp $2141
  bne -
  ldx #$0200
  stx $2142           ; destination $0200
  lda #$01
  sta $2141           ; non-zero: transfer follows
  lda #$CC
  sta $2140
- cmp $2140
  bne -
  ldy #$0000
  stz $20
UploadLoop:
  lda SpcCode,y
  sta $2141
  lda $20
  sta $2140
- cmp $2140
  bne -
  inc $20
  iny
  cpy #SpcCodeEnd-SpcCode
  bne UploadLoop
  ldx #$0200
  stx $2142           ; entry point
  stz $2141           ; zero: execute
  lda $20
  inc a               ; >= last counter + 2, non-zero
  sta $2140
  lda #$5A
- cmp $2140           ; SPC program announces itself with $5A
  bne -
  sta $1A

; ---- streaming handshake, forever ----
.IFDEF PADTEST
  lda #$80
  sta $4200           ; NMI only: no auto-joypad, so the manual read below owns the pad's
                      ; latch/shift state across frame boundaries
.ELSE
  lda #$81
  sta $4200           ; NMI + auto-joypad
.ENDIF
  stz $20             ; counter
  stz $22             ; running sum
  stz $23             ; round
Stream:
  lda $20
  asl a
  clc
  adc $23             ; data = counter*2 + round
  sta $2141
  clc
  adc $22
  sta $22
  lda $20
  sta $2140           ; counter
- cmp $2140           ; wait for the SPC to echo it
  bne -
  lda $2141           ; SPC's running sum, written before the ack
  cmp $22
  beq Match
  sta $22             ; resynchronise and count the error
  rep #$20
  .ACCU 16
  inc $12
  sep #$20
  .ACCU 8
  bra Next
Match:
  rep #$20
  .ACCU 16
  inc $10
  sep #$20
  .ACCU 8
Next:
.IFDEF PADTEST
  ; one step of a manual serial joypad read per ack: strobe, then 16 reads of $4016,
  ; so the controller's latch/shift state is live at arbitrary points of the frame
  lda $24
  bne PadShift
  lda #$01
  sta $4016           ; latch high
  stz $4016           ; latch low: buttons captured
  inc $24
  bra PadDone
PadShift:
  lda $4016
  lsr a               ; data bit -> carry
  rol $26
  rol $27
  inc $24
  lda $24
  cmp #17
  bne PadDone
  stz $24
  rep #$20
  .ACCU 16
  lda $26
  clc
  adc $28
  sta $28             ; $28-$29: sum of manually read words
  sep #$20
  .ACCU 8
PadDone:
.ENDIF
  inc $20
  bne Stream
  inc $23
  ; once per 256 bytes, stall for (frame & 31) * ~10 cycles so the CPU/SMP loop phase at
  ; the frame boundary (where the host saves) sweeps through every instruction
  rep #$20
  .ACCU 16
  lda $14
  and #$001F
  tax
  sep #$20
  .ACCU 8
- dex
  bpl -
  bra Stream

Nmi:
  rep #$30
  .ACCU 16
  .INDEX 16
  pha
  sep #$20
  .ACCU 8
  lda $4210           ; acknowledge NMI
  rep #$20
  .ACCU 16
  inc $14
  lda $4218
  sta $16
  clc
  adc $18
  sta $18
  pla
  rti
  .ACCU 8

; SPC700 program, loaded at $0200 (hand-assembled)
SpcCode:
  .DB $CD,$00         ; 0200 mov x,#$00        expected counter
  .DB $8F,$00,$00     ; 0202 mov $00,#$00      running sum
  .DB $8F,$00,$F5     ; 0205 mov $F5,#$00
  .DB $8F,$5A,$F4     ; 0208 mov $F4,#$5A      "running"
  .DB $3E,$F4         ; 020B loop: cmp x,$F4   wait for the CPU's counter
  .DB $D0,$FC         ; 020D bne loop
  .DB $E4,$F5         ; 020F mov a,$F5         data byte
  .DB $60             ; 0211 clrc
  .DB $84,$00         ; 0212 adc a,$00
  .DB $C4,$00         ; 0214 mov $00,a
  .DB $C4,$F5         ; 0216 mov $F5,a         publish sum first...
  .DB $D8,$F4         ; 0218 mov $F4,x         ...then ack (echo counter)
  .DB $3D             ; 021A inc x
  .DB $2F,$EE         ; 021B bra loop
SpcCodeEnd:
.ENDS
