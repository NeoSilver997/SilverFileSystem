import dotenv from 'dotenv';
import { fileURLToPath } from 'url';
import { dirname, join } from 'path';
dotenv.config({ path: join(dirname(fileURLToPath(import.meta.url)), '..', '.env'), quiet: true });
import jwt from 'jsonwebtoken';
import bcrypt from 'bcrypt';
import crypto from 'crypto';

// JWT secret - MUST be set in production via environment variable
// If not set, generate a random secret (will be different on each restart)
const JWT_SECRET = process.env.JWT_SECRET || (() => {
  const randomSecret = crypto.randomBytes(64).toString('hex');
  console.warn('⚠️  WARNING: JWT_SECRET not set in environment variables!');
  console.warn('⚠️  Using randomly generated secret. Set JWT_SECRET in production!');
  console.warn('⚠️  Users will need to re-login after server restart.');
  return randomSecret;
})();
const JWT_EXPIRY = '24h'; // Token expires in 24 hours

/**
 * Authentication Manager for user login and JWT token handling
 */
export class AuthManager {
  constructor(db) {
    this.db = db;
  }

  /**
   * Initialize users table in the database
   */
  async initializeUsersTable() {
    try {
      // Create users table
      await this.db.connection.execute(`
        CREATE TABLE IF NOT EXISTS users (
          id INT AUTO_INCREMENT PRIMARY KEY,
          username VARCHAR(255) NOT NULL UNIQUE,
          password_hash VARCHAR(255),
          email VARCHAR(255),
          google_id VARCHAR(255),
          profile_picture VARCHAR(512),
          auth_provider ENUM('local', 'google') DEFAULT 'local',
          is_enabled BOOLEAN DEFAULT FALSE,
          is_admin BOOLEAN DEFAULT FALSE,
          can_view_photos BOOLEAN DEFAULT TRUE,
          can_view_music BOOLEAN DEFAULT TRUE,
          can_view_videos BOOLEAN DEFAULT TRUE,
          created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
          updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
          INDEX idx_username (username),
          INDEX idx_google_id (google_id),
          INDEX idx_email (email)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
      `);
      console.log('✓ Users table initialized');

      // Add new columns if they don't exist (for existing databases)
      const columnsToAdd = [
        { name: 'is_enabled', definition: 'BOOLEAN DEFAULT FALSE' },
        { name: 'is_admin', definition: 'BOOLEAN DEFAULT FALSE' },
        { name: 'can_view_photos', definition: 'BOOLEAN DEFAULT TRUE' },
        { name: 'can_view_music', definition: 'BOOLEAN DEFAULT TRUE' },
        { name: 'can_view_videos', definition: 'BOOLEAN DEFAULT TRUE' }
      ];

      for (const column of columnsToAdd) {
        try {
          await this.db.connection.execute(`ALTER TABLE users ADD COLUMN ${column.name} ${column.definition}`);
          console.log(`✓ Added column ${column.name}`);
        } catch (e) {
          // Column already exists, ignore
        }
      }
      console.log('✓ User table columns checked');

      // Create login_history table
      await this.db.connection.execute(`
        CREATE TABLE IF NOT EXISTS login_history (
          id INT AUTO_INCREMENT PRIMARY KEY,
          user_id INT NOT NULL,
          ip_address VARCHAR(45),
          user_agent VARCHAR(512),
          auth_method ENUM('local', 'google') DEFAULT 'local',
          login_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
          INDEX idx_user_id (user_id),
          INDEX idx_login_time (login_time),
          FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
      `);
      console.log('✓ Login history table initialized');

      // Create play_history table
      await this.db.connection.execute(`
        CREATE TABLE IF NOT EXISTS play_history (
          id INT AUTO_INCREMENT PRIMARY KEY,
          user_id INT NOT NULL,
          file_id INT NOT NULL,
          ip_address VARCHAR(45),
          play_type ENUM('click', 'queue', 'auto_next', 'random') DEFAULT 'click',
          played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
          INDEX idx_user_id (user_id),
          INDEX idx_file_id (file_id),
          INDEX idx_played_at (played_at),
          INDEX idx_play_type (play_type),
          FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
      `);
      console.log('✓ Play history table initialized');
    } catch (err) {
      console.error('Failed to initialize tables:', err.message);
      throw err;
    }
  }

  /**
   * Create a default admin user if no users exist
   */
  async createDefaultUser() {
    try {
      const [rows] = await this.db.connection.query('SELECT COUNT(*) as count FROM users');
      
      if (rows[0].count === 0) {
        // Check if admin credentials are provided via environment variables
        const defaultUsername = process.env.ADMIN_USERNAME || 'admin';
        let defaultPassword;
        
        if (process.env.ADMIN_PASSWORD) {
          defaultPassword = process.env.ADMIN_PASSWORD;
        } else {
          // Generate a random password if not provided
          defaultPassword = crypto.randomBytes(16).toString('hex');
          
          // Only log credentials in development/first setup
          // In production, credentials should be set via environment variables
          if (process.env.NODE_ENV !== 'production') {
            console.log('═'.repeat(70));
            console.log('⚠️  IMPORTANT: No ADMIN_PASSWORD environment variable set!');
            console.log('⚠️  Generated random password for admin user:');
            console.log('');
            console.log(`   Username: ${defaultUsername}`);
            console.log(`   Password: ${defaultPassword}`);
            console.log('');
            console.log('⚠️  Please save this password! It will not be shown again.');
            console.log('⚠️  Set ADMIN_PASSWORD environment variable for production use.');
            console.log('═'.repeat(70));
          } else {
            console.error('❌ PRODUCTION ERROR: ADMIN_PASSWORD must be set in environment!');
            throw new Error('ADMIN_PASSWORD environment variable is required in production');
          }
        }
        
        const passwordHash = await bcrypt.hash(defaultPassword, 10);
        
        await this.db.connection.execute(
          'INSERT INTO users (username, password_hash, is_enabled, is_admin, can_view_photos, can_view_music, can_view_videos) VALUES (?, ?, TRUE, TRUE, TRUE, TRUE, TRUE)',
          [defaultUsername, passwordHash]
        );
        
        // Only show this message if using environment variable password
        if (process.env.ADMIN_PASSWORD) {
          console.log(`✓ Default user created (username: ${defaultUsername})`);
        }
      }
    } catch (err) {
      console.error('Failed to create default user:', err.message);
      throw err;
    }
  }

  /**
   * Register a new user
   */
  async register(username, password) {
    try {
      // Validate input
      if (!username || username.length < 3) {
        throw new Error('Username must be at least 3 characters long');
      }
      if (!password || password.length < 6) {
        throw new Error('Password must be at least 6 characters long');
      }

      // Check if user already exists
      const [existing] = await this.db.connection.query(
        'SELECT id FROM users WHERE username = ?',
        [username]
      );

      if (existing.length > 0) {
        throw new Error('Username already exists');
      }

      // Hash password
      const passwordHash = await bcrypt.hash(password, 10);

      // Insert new user (disabled by default, requires admin approval)
      await this.db.connection.execute(
        'INSERT INTO users (username, password_hash, is_enabled) VALUES (?, ?, FALSE)',
        [username, passwordHash]
      );

      return { success: true, message: 'User registered successfully. Please wait for admin approval before logging in.' };
    } catch (err) {
      throw err;
    }
  }

  /**
   * Login user and generate JWT token
   */
  async login(username, password) {
    try {
      // Validate input
      username = typeof username === 'string' ? username.trim() : username;
      password = typeof password === 'string' ? password : password;
      if (!username || !password) {
        throw new Error('Username and password are required');
      }

      // Get user from database (exact match first, then case-insensitive)
      let [users] = await this.db.connection.query(
        'SELECT id, username, password_hash, auth_provider, is_enabled, can_view_photos, can_view_music, can_view_videos FROM users WHERE username = ?',
        [username]
      );
      if (users.length === 0) {
        [users] = await this.db.connection.query(
          'SELECT id, username, password_hash, auth_provider, is_enabled, can_view_photos, can_view_music, can_view_videos FROM users WHERE LOWER(username) = LOWER(?)',
          [username]
        );
      }

      if (users.length === 0) {
        throw new Error('Invalid username or password');
      }

      const user = users[0];

      // Google-only accounts have no local password
      if (!user.password_hash) {
        throw new Error('This account uses Google Sign-In. Please use Continue with Google.');
      }

      // Verify password
      const isValidPassword = await bcrypt.compare(password, user.password_hash);

      if (!isValidPassword) {
        throw new Error('Invalid username or password');
      }

      // Check if user is enabled
      if (!user.is_enabled) {
        throw new Error('Your account is pending admin approval. Please contact an administrator.');
      }

      // Generate JWT token with permissions
      const token = jwt.sign(
        { 
          id: user.id, 
          username: user.username,
          permissions: {
            photos: user.can_view_photos,
            music: user.can_view_music,
            videos: user.can_view_videos
          }
        },
        JWT_SECRET,
        { expiresIn: JWT_EXPIRY }
      );

      return {
        success: true,
        token,
        user: {
          id: user.id,
          username: user.username,
          permissions: {
            photos: user.can_view_photos,
            music: user.can_view_music,
            videos: user.can_view_videos
          }
        }
      };
    } catch (err) {
      throw err;
    }
  }

  /**
   * Verify JWT token
   */
  verifyToken(token) {
    try {
      const decoded = jwt.verify(token, JWT_SECRET);
      return { valid: true, decoded };
    } catch (err) {
      return { valid: false, error: err.message };
    }
  }

  /**
   * Find or create a user from Google OAuth profile
   */
  async findOrCreateGoogleUser(profile) {
    try {
      // Check if user already exists with this Google ID
      const [existingUsers] = await this.db.connection.query(
        'SELECT id, username, email, profile_picture, is_enabled, can_view_photos, can_view_music, can_view_videos FROM users WHERE google_id = ?',
        [profile.id]
      );

      if (existingUsers.length > 0) {
        // User exists, check if enabled
        const user = existingUsers[0];
        
        if (!user.is_enabled) {
          throw new Error('Your account is pending admin approval. Please contact an administrator.');
        }
        
        const newProfilePic = profile.photos && profile.photos.length > 0 ? profile.photos[0].value : null;
        
        if (newProfilePic && newProfilePic !== user.profile_picture) {
          await this.db.connection.execute(
            'UPDATE users SET profile_picture = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?',
            [newProfilePic, user.id]
          );
        }

        return {
          id: user.id,
          username: user.username,
          email: user.email,
          profile_picture: newProfilePic || user.profile_picture,
          can_view_photos: user.can_view_photos,
          can_view_music: user.can_view_music,
          can_view_videos: user.can_view_videos
        };
      }

      // User doesn't exist, create new user
      const email = profile.emails && profile.emails.length > 0 ? profile.emails[0].value : null;
      const username = profile.displayName || email?.split('@')[0] || `google_${profile.id}`;
      const profilePicture = profile.photos && profile.photos.length > 0 ? profile.photos[0].value : null;

      // Check if username already exists, if so, append random suffix
      const [usernameCheck] = await this.db.connection.query(
        'SELECT id FROM users WHERE username = ?',
        [username]
      );

      let finalUsername = username;
      if (usernameCheck.length > 0) {
        finalUsername = `${username}_${crypto.randomBytes(4).toString('hex')}`;
      }

      // Insert new user (disabled by default, requires admin approval)
      const [result] = await this.db.connection.execute(
        `INSERT INTO users (username, email, google_id, profile_picture, auth_provider, is_enabled, can_view_photos, can_view_music, can_view_videos) 
         VALUES (?, ?, ?, ?, 'google', FALSE, TRUE, TRUE, TRUE)`,
        [finalUsername, email, profile.id, profilePicture]
      );

      return {
        id: result.insertId,
        username: finalUsername,
        email: email,
        profile_picture: profilePicture,
        can_view_photos: true,
        can_view_music: true,
        can_view_videos: true
      };
    } catch (err) {
      console.error('Error in findOrCreateGoogleUser:', err);
      throw err;
    }
  }

  /**
   * Generate JWT token for Google OAuth user
   */
  generateTokenForUser(user) {
    const token = jwt.sign(
      {
        id: user.id,
        username: user.username,
        email: user.email,
        permissions: {
          photos: user.can_view_photos !== false,
          music: user.can_view_music !== false,
          videos: user.can_view_videos !== false
        }
      },
      JWT_SECRET,
      { expiresIn: JWT_EXPIRY }
    );

    return {
      success: true,
      token,
      user: {
        id: user.id,
        username: user.username,
        email: user.email,
        profile_picture: user.profile_picture,
        permissions: {
          photos: user.can_view_photos !== false,
          music: user.can_view_music !== false,
          videos: user.can_view_videos !== false
        }
      }
    };
  }

  /**
   * Record user login history
   */
  async recordLoginHistory(userId, ipAddress, authMethod = 'local', userAgent = null) {
    try {
      await this.db.connection.execute(
        `INSERT INTO login_history (user_id, ip_address, user_agent, auth_method) 
         VALUES (?, ?, ?, ?)`,
        [userId, ipAddress, userAgent, authMethod]
      );
    } catch (err) {
      console.error('Error recording login history:', err);
      // Don't throw - login should succeed even if history recording fails
    }
  }

  /**
   * Record media play history
   */
  async recordPlayHistory(userId, fileId, ipAddress, playType = 'click') {
    try {
      await this.db.connection.execute(
        `INSERT INTO play_history (user_id, file_id, ip_address, play_type) 
         VALUES (?, ?, ?, ?)`,
        [userId, fileId, ipAddress, playType]
      );
    } catch (err) {
      console.error('Error recording play history:', err);
      // Don't throw - playback should succeed even if history recording fails
    }
  }

  /**
   * Get user login history
   */
  async getLoginHistory(userId, limit = 50) {
    try {
      const [rows] = await this.db.connection.query(
        `SELECT id, ip_address, user_agent, auth_method, login_time 
         FROM login_history 
         WHERE user_id = ? 
         ORDER BY login_time DESC 
         LIMIT ?`,
        [userId, limit]
      );
      return rows;
    } catch (err) {
      console.error('Error fetching login history:', err);
      return [];
    }
  }

  /**
   * Get user play history
   */
  async getPlayHistory(userId, limit = 100) {
    try {
      const [rows] = await this.db.connection.query(
        `SELECT ph.id, ph.file_id, ph.ip_address, ph.play_type, ph.played_at, 
                sf.name, sf.path, sf.size 
         FROM play_history ph
         LEFT JOIN scanned_files sf ON ph.file_id = sf.id
         WHERE ph.user_id = ? 
         ORDER BY ph.played_at DESC 
         LIMIT ?`,
        [userId, limit]
      );
      return rows;
    } catch (err) {
      console.error('Error fetching play history:', err);
      return [];
    }
  }

  /**
   * Get all users (admin only)
   */
  async getAllUsers() {
    try {
      const [rows] = await this.db.connection.query(
        `SELECT id, username, email, auth_provider, is_enabled, is_admin, created_at 
         FROM users 
         ORDER BY created_at DESC`
      );
      return rows;
    } catch (err) {
      console.error('Error fetching users:', err);
      return [];
    }
  }

  /**
   * Get pending users (not yet enabled)
   */
  async getPendingUsers() {
    try {
      const [rows] = await this.db.connection.query(
        `SELECT id, username, email, auth_provider, created_at 
         FROM users 
         WHERE is_enabled = FALSE 
         ORDER BY created_at DESC`
      );
      return rows;
    } catch (err) {
      console.error('Error fetching pending users:', err);
      return [];
    }
  }

  /**
   * Enable a user account
   */
  async enableUser(userId) {
    try {
      const [result] = await this.db.connection.execute(
        'UPDATE users SET is_enabled = TRUE WHERE id = ?',
        [userId]
      );
      
      if (result.affectedRows === 0) {
        throw new Error('User not found');
      }
      
      return { success: true, message: 'User enabled successfully' };
    } catch (err) {
      throw err;
    }
  }

  /**
   * Disable a user account
   */
  async disableUser(userId) {
    try {
      const [result] = await this.db.connection.execute(
        'UPDATE users SET is_enabled = FALSE WHERE id = ?',
        [userId]
      );
      
      if (result.affectedRows === 0) {
        throw new Error('User not found');
      }
      
      return { success: true, message: 'User disabled successfully' };
    } catch (err) {
      throw err;
    }
  }

  /**
   * Check if user is admin
   */
  async isAdmin(userId) {
    try {
      const [rows] = await this.db.connection.query(
        'SELECT is_admin FROM users WHERE id = ?',
        [userId]
      );
      
      return rows.length > 0 && rows[0].is_admin === 1;
    } catch (err) {
      console.error('Error checking admin status:', err);
      return false;
    }
  }

  /**
   * Update user permissions
   */
  async updateUserPermissions(userId, permissions) {
    try {
      const updates = [];
      const values = [];
      
      if (permissions.photos !== undefined) {
        updates.push('can_view_photos = ?');
        values.push(permissions.photos);
      }
      if (permissions.music !== undefined) {
        updates.push('can_view_music = ?');
        values.push(permissions.music);
      }
      if (permissions.videos !== undefined) {
        updates.push('can_view_videos = ?');
        values.push(permissions.videos);
      }
      
      if (updates.length === 0) {
        throw new Error('No permissions to update');
      }
      
      values.push(userId);
      
      const [result] = await this.db.connection.execute(
        `UPDATE users SET ${updates.join(', ')} WHERE id = ?`,
        values
      );
      
      if (result.affectedRows === 0) {
        throw new Error('User not found');
      }
      
      return { success: true, message: 'User permissions updated successfully' };
    } catch (err) {
      throw err;
    }
  }

  /**
   * Get user permissions
   */
  async getUserPermissions(userId) {
    try {
      const [rows] = await this.db.connection.query(
        'SELECT can_view_photos, can_view_music, can_view_videos, is_admin FROM users WHERE id = ?',
        [userId]
      );
      
      if (rows.length === 0) {
        throw new Error('User not found');
      }
      
      return {
        photos: rows[0].can_view_photos === 1,
        music: rows[0].can_view_music === 1,
        videos: rows[0].can_view_videos === 1,
        is_admin: rows[0].is_admin === 1
      };
    } catch (err) {
      throw err;
    }
  }
}

/**
 * Express middleware to protect routes with JWT authentication
 * Caches permissions to avoid DB hit on every request
 */
const permissionsCache = new Map();
const PERMISSIONS_CACHE_TTL = 30 * 1000; // 30 seconds

export function clearPermissionsCache(userId = null) {
  if (userId) {
    permissionsCache.delete(`user_${userId}`);
  } else {
    permissionsCache.clear();
  }
}

export function authMiddleware(authManager) {
  return async (req, res, next) => {
    try {
      // Get token from Authorization header
      let token = null;
      const authHeader = req.headers.authorization;

      if (authHeader && authHeader.startsWith('Bearer ')) {
        token = authHeader.split(' ')[1];
      } else if (req.cookies && req.cookies.silverfs_token) {
        token = req.cookies.silverfs_token;
      }
      
      if (!token) {
        return res.status(401).json({ error: 'No token provided' });
      }
      
      // Verify token
      try {
        const decoded = jwt.verify(token, JWT_SECRET);
        
        // Fetch permissions from cache or database
        const cacheKey = `user_${decoded.id}`;
        const cached = permissionsCache.get(cacheKey);
        
        if (cached && (Date.now() - cached.time) < PERMISSIONS_CACHE_TTL) {
          decoded.permissions = cached.permissions;
        } else {
          try {
            const permissions = await authManager.getUserPermissions(decoded.id);
            decoded.permissions = permissions;
            permissionsCache.set(cacheKey, { permissions, time: Date.now() });
          } catch (err) {
            console.warn(`Failed to fetch permissions for user ${decoded.id}: ${err.message}`);
            return res.status(500).json({ error: 'Unable to verify current permissions' });
          }
        }
        
        req.user = decoded;
        next();
      } catch (err) {
        return res.status(401).json({ error: 'Invalid or expired token' });
      }
    } catch (err) {
      console.error('Authentication error:', err);
      return res.status(500).json({ error: 'Authentication error' });
    }
  };
}

/**
 * Express middleware to protect admin-only routes
 * Must be used after authMiddleware
 */
export function adminMiddleware(authManager) {
  return async (req, res, next) => {
    try {
      if (!req.user || !req.user.id) {
        return res.status(401).json({ error: 'Authentication required' });
      }
      
      const isAdmin = await authManager.isAdmin(req.user.id);
      
      if (!isAdmin) {
        return res.status(403).json({ error: 'Admin access required' });
      }
      
      next();
    } catch (err) {
      return res.status(500).json({ error: 'Authorization error' });
    }
  };
}

function hasPermission(req, permissionName) {
  return Boolean(req.user?.permissions?.[permissionName] || req.user?.permissions?.is_admin);
}

/**
 * Express middleware to check photo viewing permission
 * Must be used after authMiddleware
 */
export function requirePhotoPermission(req, res, next) {
  if (!hasPermission(req, 'photos')) {
    return res.status(403).json({ error: 'You do not have permission to view photos' });
  }
  next();
}

/**
 * Express middleware to check music viewing permission
 * Must be used after authMiddleware
 */
export function requireMusicPermission(req, res, next) {
  if (!hasPermission(req, 'music')) {
    return res.status(403).json({ error: 'You do not have permission to view music' });
  }
  next();
}

/**
 * Express middleware to check video viewing permission
 * Must be used after authMiddleware
 */
export function requireVideoPermission(req, res, next) {
  if (!hasPermission(req, 'videos')) {
    return res.status(403).json({ error: 'You do not have permission to view videos' });
  }
  next();
}


