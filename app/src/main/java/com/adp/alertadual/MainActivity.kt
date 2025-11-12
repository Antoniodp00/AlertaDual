package com.adp.alertadual

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.adp.alertadual.databinding.ActivityMainBinding
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    // ViewBinding
    private lateinit var binding: ActivityMainBinding

    // Gestión del Sensor (RA2.d)
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null

    //  Lógica de Detección (La "Utilidad")
    // Umbrales de fuerza G (m/s^2). Un teléfono quieto está en ~9.8
    // Un "impacto" es una fuerza G muy alta.
    private val IMPACT_THRESHOLD = 25.0f // (ej. > 2.5 G)
    // Una "agitación" es una fuerza media-alta repetida.
    private val SHAKE_THRESHOLD = 15.0f // (ej. > 1.5 G)

    // Cooldown para evitar múltiples alertas seguidas
    private val COOLDOWN_MS = 5000L // 5 segundos
    private var lastEventTime = 0L

    // Estado de la App
    private var isActivated = false
    private var callNumber: String? = null
    private var smsNumber: String? = null


    // 1. INICIALIZACIÓN Y GESTIÓN DE PERMISOS
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configurar ViewBinding
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Inicializar el SensorManager (RA2.d)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (accelerometer == null) {
            // El dispositivo no tiene acelerómetro, informamos al usuario
            binding.textStatus.text = "Error: Acelerómetro no disponible"
            binding.buttonActivate.isEnabled = false
            Toast.makeText(this, "No se encontró acelerómetro", Toast.LENGTH_SHORT).show()
        }

        // Configurar el botón principal
        binding.buttonActivate.setOnClickListener {
            if (isActivated) {
                deactivateService()
            } else {
                activateService()
            }
        }
    }

    // Launcher para pedir permisos (CALL_PHONE y SEND_SMS)
    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->

            // Comprobamos si TODOS los permisos fueron concedidos
            val allGranted = permissions.entries.all { it.value }

            if (allGranted) {
                // Si tenemos permisos, procedemos a registrar el sensor y activar
                Log.d("AlertaDual", "Todos los permisos concedidos.")
                registerSensorAndActivate()
            } else {
                // Si no, informamos al usuario. No podemos activar.
                Log.w("AlertaDual", "Uno o más permisos fueron denegados.")
                Toast.makeText(this, "Se requieren ambos permisos para activar", Toast.LENGTH_LONG).show()
            }
        }


    // 2. LÓGICA DE ACTIVACIÓN / DESACTIVACIÓN
    /**
     * Se llama al pulsar "Activar". Valida los números y pide permisos.
     */
    private fun activateService() {
        // 1. Leer los números de la interfaz
        callNumber = binding.editTextCallNumber.text.toString()
        smsNumber = binding.editTextSmsNumber.text.toString()

        // 2. Validar que no estén vacíos
        if (callNumber.isNullOrBlank() || smsNumber.isNullOrBlank()) {
            Toast.makeText(this, "Por favor, introduce ambos números", Toast.LENGTH_SHORT).show()
            return
        }

        // 3. Pedir permisos. El resto de la lógica sigue en el callback del 'permissionsLauncher'
        val permissionsToRequest = arrayOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS
        )
        permissionsLauncher.launch(permissionsToRequest)
    }

    /**
     * Se llama SOLO DESPUÉS de que los permisos sean concedidos.
     * Registra el sensor y actualiza la UI.
     */
    private fun registerSensorAndActivate() {
        // Registrar el listener del sensor
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)

        // Actualizar estado y UI
        isActivated = true
        binding.textStatus.text = "Servicio Activado"
        binding.textStatus.setTextColor(ContextCompat.getColor(this, android.R.color.holo_green_dark))
        binding.buttonActivate.text = "Desactivar Alertas"

        // Bloquear los campos de texto
        binding.editTextCallNumber.isEnabled = false
        binding.editTextSmsNumber.isEnabled = false
    }

    /**
     * Se llama al pulsar "Desactivar". Detiene el sensor y resetea la UI.
     */
    private fun deactivateService() {
        // Detener el listener del sensor para ahorrar batería
        sensorManager.unregisterListener(this)

        // Actualizar estado y UI
        isActivated = false
        binding.textStatus.text = "Servicio Desactivado"
        binding.textStatus.setTextColor(ContextCompat.getColor(this, android.R.color.black))
        binding.buttonActivate.text = "Activar Alertas"

        // Desbloquear los campos de texto
        binding.editTextCallNumber.isEnabled = true
        binding.editTextSmsNumber.isEnabled = true

        Log.d("AlertaDual", "Servicio desactivado.")
    }


    // 3. LÓGICA DEL SENSOR (UTILIDAD - RA2.d)

    override fun onSensorChanged(event: SensorEvent?) {
        // Solo procesamos si el servicio está activo
        if (!isActivated || event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) {
            return
        }

        // Comprobar el cooldown
        val currentTime = System.currentTimeMillis()
        if ((currentTime - lastEventTime) < COOLDOWN_MS) {
            return
        }

        // Extraer valores de aceleración
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        // Calcular la magnitud de la fuerza G (sin la gravedad)
        // O, más simple, la magnitud total (incluyendo gravedad)
        val acceleration = sqrt(x * x + y * y + z * z)

        // 1. Detección de IMPACTO (fuerza G muy alta)
        if (acceleration > IMPACT_THRESHOLD) {
            Log.i("AlertaDual", "¡IMPACTO DETECTADO! Fuerza: $acceleration")
            lastEventTime = currentTime // Reiniciar cooldown
            triggerCallAlert()//Disparar conexión LLAMADA
            // 2. Detección de AGITACIÓN (fuerza G media-alta)
        } else if (acceleration > SHAKE_THRESHOLD) {
            Log.i("AlertaDual", "¡AGITACIÓN DETECTADA! Fuerza: $acceleration")
            lastEventTime = currentTime // Reiniciar cooldown
            triggerSmsAlert() // <-- Disparar conexión SMS
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No es necesario para esta app
    }


    // 4. LÓGICA DE CONEXIÓN (RA2.c)
    /**
     * Inicia la LLAMADA de emergencia.
     * Esta es una de las funcionalidades de conexión (RA2.c).
     */
    private fun triggerCallAlert() {
        if (callNumber.isNullOrBlank()) return

        Toast.makeText(this, "Agitación detectada... Iniciando llamada.", Toast.LENGTH_LONG).show()

        try {
            val callIntent = Intent(Intent.ACTION_CALL)
            callIntent.data = Uri.parse("tel:$callNumber")

            // Esta línea requiere el permiso CALL_PHONE, que ya hemos verificado.
            startActivity(callIntent)

        } catch (ex: SecurityException) {
            Log.e("AlertaDual", "Error de seguridad al llamar.", ex)
            Toast.makeText(this, "Error de permiso al llamar.", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Envía el SMS de emergencia.
     * Esta es la segunda funcionalidad de conexión (RA2.c).
     */
    private fun triggerSmsAlert() {
        if (smsNumber.isNullOrBlank()) return

        Toast.makeText(this, "Impacto detectado... Enviando SMS.", Toast.LENGTH_LONG).show()

        try {
            // Usamos SmsManager para enviar el SMS directamente
            val smsManager = SmsManager.getDefault()
            val mensaje = "¡ALERTA DE EMERGENCIA! Se detectó un impacto o caída. Esta es una alerta automática."

            // Esta línea requiere el permiso SEND_SMS, que ya hemos verificado.
            smsManager.sendTextMessage(smsNumber, null, mensaje, null, null)

        } catch (ex: SecurityException) {
            Log.e("AlertaDual", "Error de seguridad al enviar SMS.", ex)
            Toast.makeText(this, "Error de permiso al enviar SMS.", Toast.LENGTH_SHORT).show()
        }
    }

    // 5. GESTIÓN DEL CICLO DE VIDA
    override fun onDestroy() {
        super.onDestroy()
        // Asegurarnos de que el sensor se apaga cuando la app se destruye
        sensorManager.unregisterListener(this)
    }
}