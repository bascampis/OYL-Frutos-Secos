
-- Crear el administrador solo si no existe
INSERT INTO users
(name, email, phone, address, role, salt, password_hash)
SELECT
    'Administrador OYL',
    'admin@admin.cl',
    '+56911111111',
    'Bodega central',
    'ADMIN',
    'oyl-seed',
    '0fd211d1a109523cfa93a4df947692cdc4c5be809b6b4ee0e06ab1ba09b65376'
WHERE NOT EXISTS (
    SELECT 1 FROM users
    WHERE email = 'admin@admin.cl'
);

-- Crear el cliente de demostracion solo si no existe
INSERT INTO users
(name, email, phone, address, role, salt, password_hash)
SELECT
    'Cliente Demo',
    'cliente@cliente.cl',
    '+56922222222',
    'Av. Siempre Viva 123',
    'CLIENT',
    'oyl-seed',
    '0fd211d1a109523cfa93a4df947692cdc4c5be809b6b4ee0e06ab1ba09b65376'
WHERE NOT EXISTS (
    SELECT 1 FROM users
    WHERE email = 'cliente@cliente.cl'
);
